package com.auction.app.server.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.PaymentRequestDTO;
import com.auction.app.common.dto.PaymentResultDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Admin;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import com.auction.app.server.service.AccountService;
import com.auction.app.server.service.AuctionHandler;
import com.auction.app.server.service.AuctionManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Xử lý tuần tự message của một client trên một worker riêng.
 */
final class ClientHandler implements Runnable, AutoCloseable {

    private static final System.Logger LOGGER =
            System.getLogger(ClientHandler.class.getName());

    private final Socket socket;
    private final MessageDispatcher dispatcher;
    private final AuctionManager auctionManager;
    private final AuctionHandler auctionHandler;
    private final AccountHandler accountHandler;
    private final ProductCatalogHandler productCatalogHandler;
    private final Consumer<Auction> auctionCreator;
    private final Consumer<ClientHandler> onClose;
    private final Consumer<ClientHandler> onReady;
    private final Object writeLock = new Object();

    private BufferedWriter output;
    private BufferedReader input;
    private volatile boolean open = true;
    private volatile User currentUser;
    private final AccountService accountService;

    ClientHandler(
            Socket socket,
            MessageDispatcher dispatcher,
            AuctionManager auctionManager, AccountHandler accountHandler,
            ProductCatalogHandler productCatalogHandler,
            Consumer<ClientHandler> onClose,
            Consumer<ClientHandler> onReady,
            AccountService accountService,
            Consumer<Auction> auctionCreator) {
        this.socket = Objects.requireNonNull(socket, "socket");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.auctionManager = Objects.requireNonNull(auctionManager, "auctionManager");
        this.auctionHandler = new AuctionHandler(auctionManager);
        this.accountHandler = accountHandler;
        this.productCatalogHandler =
                Objects.requireNonNull(productCatalogHandler, "productCatalogHandler");
        this.auctionCreator = Objects.requireNonNull(auctionCreator, "auctionCreator");
        this.onClose = Objects.requireNonNull(onClose, "onClose");
        this.onReady = Objects.requireNonNull(onReady, "onReady");
        this.accountService = Objects.requireNonNull(accountService, "accountService");
    }

    // Vòng lặp chính của worker: mở luồng UTF-8, đọc từng dòng JSON, giải mã và chuyển tới bộ xử lý.
    @Override
    public void run() {
        try (Socket managedSocket = socket) {
            // Dùng luồng văn bản UTF-8 thay cho ObjectInputStream/ObjectOutputStream (Week 15).
            output = new BufferedWriter(
                    new OutputStreamWriter(managedSocket.getOutputStream(), StandardCharsets.UTF_8));
            input = new BufferedReader(
                    new InputStreamReader(managedSocket.getInputStream(), StandardCharsets.UTF_8));
            onReady.accept(this);

            while (open) {
                String line = input.readLine();
                if (line == null) {
                    LOGGER.log(System.Logger.Level.DEBUG, "Client đã đóng kết nối.");
                    break;
                }
                if (line.isBlank()) {
                    sendError("Message không hợp lệ.");
                    continue;
                }
                // Giải mã dòng JSON thành NetworkMessage; nếu sai cú pháp chỉ trả ERROR, không làm sập kết nối.
                NetworkMessage message;
                try {
                    message = NetworkMessageJsonCodec.decode(line);
                } catch (IllegalArgumentException exception) {
                    sendError(exception.getMessage());
                    continue;
                }
                handle(message);
            }
        } catch (IOException exception) {
            if (open) {
                LOGGER.log(System.Logger.Level.INFO, "Lỗi kết nối client.", exception);
            }
        } finally {
            open = false;
            onClose.accept(this);
            closeStreams();
        }
    }

    /**
     * Điều phối các thông điệp nhận được từ client tới bộ xử lý tương ứng
     * (quản lý danh mục sản phẩm, tạo phiên đấu giá, thanh toán hoặc dispatcher chung).
     *
     * @param message thông điệp mạng nhận được từ luồng đọc của client
     * @throws IOException nếu xảy ra lỗi gửi phản hồi qua luồng ghi socket
     */
    private void handle(NetworkMessage message) throws IOException {
        switch (message.getType()) {
            case NetworkMessage.PRODUCT_LIST,
                 NetworkMessage.PRODUCT_CREATE,
                 NetworkMessage.PRODUCT_UPDATE,
                 NetworkMessage.PRODUCT_DELETE -> {
                // Kiểm tra lại trạng thái active trực tiếp để chặn ngay nếu Admin vừa khóa tài khoản.
                User user = refreshCurrentUser();
                if (user != null && !user.isActive()) {
                    sendError("Tài khoản của bạn đã bị khóa bởi quản trị viên.");
                } else {
                    send(productCatalogHandler.handle(message, user));
                }
            }

            case NetworkMessage.CREATE_AUCTION ->
                    handleCreateAuction(message);

            case NetworkMessage.PLACE_BID ->
                    handlePlaceBid(message);

            case NetworkMessage.USER_LIST,
                 NetworkMessage.USER_LOCK,
                 NetworkMessage.USER_UNLOCK,
                 NetworkMessage.AUCTION_CANCEL ->
                    handleAdminAction(message);

            case NetworkMessage.PAYMENT_REQUEST -> handlePayment(message);
            default -> {
                NetworkMessage response = dispatcher.dispatch(message);
                updateSessionUser(response);
                if (response != null) {
                    send(response);
                }
            }
        }
    }

    /**
     * Cập nhật danh tính người dùng ({@code currentUser}) cho phiên kết nối hiện tại
     * nếu phản hồi từ dispatcher là kết quả đăng nhập thành công.
     *
     * @param response thông điệp phản hồi vừa được xử lý từ {@link MessageDispatcher}
     */
    private void updateSessionUser(NetworkMessage response) {
        if (response == null) {
            return;
        }
        if (NetworkMessage.LOGIN_RESULT.equals(response.getType())) {
            if (response.getPayload() instanceof LoginResultDTO loginResult) {
                if (loginResult.success() && loginResult.userId() != null) {
                    this.currentUser = accountService.findById(loginResult.userId()).orElse(null);
                } else {
                    this.currentUser = null;
                }
            }
        }
    }

    // Mã hóa NetworkMessage thành 1 dòng JSON kết thúc bằng '\n' và đồng bộ ghi bằng writeLock.
    boolean send(NetworkMessage message) {
        if (!open || message == null) {
            return false;
        }
        try {
            String json = NetworkMessageJsonCodec.encode(message);
            synchronized (writeLock) {
                if (output == null) {
                    return false;
                }
                output.write(json);
                output.write('\n');
                output.flush();
            }
            return true;
        } catch (IOException | IllegalArgumentException exception) {
            close();
            return false;
        }
    }

    private void sendError(String message) {
        send(new NetworkMessage(
                NetworkMessage.ERROR,
                message == null || message.isBlank()
                        ? "Yêu cầu bị từ chối."
                        : message));
    }

    /**
     * Xác thực quyền bán hàng, kiểm tra dữ liệu đầu vào và khởi tạo phiên đấu giá mới
     * cho sản phẩm thuộc quyền sở hữu của người bán, sau đó gửi kết quả về client.
     *
     * @param message thông điệp mạng chứa {@link CreateAuctionRequestDTO}
     */
    private void handleCreateAuction(NetworkMessage message) {
        String responseType = NetworkMessage.CREATE_AUCTION_RESULT;

        User user = refreshCurrentUser();
        if (user != null && !user.isActive()) {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            null,
                            false,
                            "Tài khoản của bạn đã bị khóa bởi quản trị viên."));
            return;
        }
        if (user == null
                || !user.canSell()
                || !(user instanceof Seller seller)) {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            null,
                            false,
                            "Chỉ người bán (SELLER) mới có quyền tạo phiên đấu giá."));
            return;
        }

        final String productId;
        final long durationMinutes;
        if (message.getPayload() instanceof CreateAuctionRequestDTO req) {
            productId = req.productId();
            durationMinutes = req.durationMinutes();
        } else {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(null, false, "Dữ liệu tạo phiên không hợp lệ."));
            return;
        }

        if (durationMinutes <= 0) {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            null,
                            false,
                            "Thời lượng đấu giá phải lớn hơn 0 phút."));
            return;
        }

        Product product =
                productCatalogHandler.findOwnedProduct(productId, seller);
        if (product == null) {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            null,
                            false,
                            "Không tìm thấy sản phẩm thuộc quyền sở hữu của bạn."));
            return;
        }

        try {
            // Handler mạng đã xác thực seller và tra sản phẩm. Service thực thi việc tạo phiên.
            AuctionDTO auction = auctionHandler.createAuction(
                    new CreateAuctionRequestDTO(productId, durationMinutes), seller, product, auctionCreator);
            String auctionId = auction.auctionId();

            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            auctionId,
                            true,
                            "Đã mở phiên đấu giá " + auctionId + " thành công."));
        } catch (UncheckedIOException exception) {
            LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu phiên mới.", exception);
            sendCreateAuctionResult(responseType, new ProductResultDTO(
                    null, false, "Không thể lưu phiên đấu giá. Vui lòng thử lại."));
        } catch (RuntimeException exception) {
            sendCreateAuctionResult(
                    responseType,
                    new ProductResultDTO(
                            null,
                            false,
                            "Không thể tạo phiên: " + exception.getMessage()));
        }
    }

    // Kiểm tra đăng nhập, trạng thái active mới nhất, quyền BIDDER và chống giả mạo bidderId trước khi đặt giá.
    private void handlePlaceBid(NetworkMessage message) {
        User user = refreshCurrentUser();
        if (user == null) {
            sendError("Bạn cần đăng nhập để đặt giá.");
            return;
        }
        if (!user.isActive()) {
            sendError("Tài khoản của bạn đã bị khóa bởi quản trị viên.");
            return;
        }
        if (!(user instanceof Bidder)) {
            sendError("Chỉ tài khoản người mua (BIDDER) mới có quyền đặt giá.");
            return;
        }
        if (!(message.getPayload() instanceof BidRequestDTO request)) {
            sendError("Payload PLACE_BID không hợp lệ.");
            return;
        }
        if (!user.getId().equals(request.bidderId())) {
            sendError("Không thể đặt giá thay cho người dùng khác.");
            return;
        }

        NetworkMessage response = dispatcher.dispatch(message);
        if (response != null) {
            send(response);
        }
    }

    // Xác thực quyền quản trị (ADMIN đang hoạt động) trước khi cho phép xem/khóa user hoặc hủy phiên.
    private void handleAdminAction(NetworkMessage message) {
        User user = refreshCurrentUser();
        if (user == null || !user.isActive() || !(user instanceof Admin)) {
            sendError("Chỉ quản trị viên (ADMIN) mới có quyền thực hiện thao tác này.");
            return;
        }
        NetworkMessage response = switch (message.getType()) {
            case NetworkMessage.USER_LIST,
                 NetworkMessage.USER_LOCK,
                 NetworkMessage.USER_UNLOCK ->
                    accountHandler.handleAdminRequest(message, currentUser.getId());
            default -> dispatcher.dispatch(message);
        };;
        if (response != null) {
            send(response);
        }
    }

    // Đồng bộ lại đối tượng User mới nhất từ AccountService để lệnh khóa/mở khóa có hiệu lực tức thì.
    private User refreshCurrentUser() {
        User cached = currentUser;
        if (cached == null) {
            return null;
        }
        User latest = accountService.findById(cached.getId()).orElse(null);
        this.currentUser = latest;
        return latest;
    }

    /**
     * Xác thực phiên đăng nhập và xử lý yêu cầu thanh toán từ client,
     * sau đó gửi kết quả thanh toán về qua socket.
     *
     * @param message thông điệp mạng chứa {@link PaymentRequestDTO}
     */
    private void handlePayment(NetworkMessage message) {
        // Xác thực phiên đăng nhập và trạng thái tài khoản mới nhất.
        User user = refreshCurrentUser();
        if (user == null) {
            send(new NetworkMessage(
                    NetworkMessage.PAYMENT_RESULT,
                    new PaymentResultDTO(null, false, "Vui lòng đăng nhập trước khi thanh toán.")));
            return;
        }
        if (!user.isActive()) {
            send(new NetworkMessage(
                    NetworkMessage.PAYMENT_RESULT,
                    new PaymentResultDTO(null, false, "Tài khoản của bạn đã bị khóa bởi quản trị viên.")));
            return;
        }

        // Kiểm tra dữ liệu đầu vào.
        if (!(message.getPayload() instanceof PaymentRequestDTO request)
                || request.auctionId() == null
                || request.auctionId().isBlank()) {
            send(new NetworkMessage(
                    NetworkMessage.PAYMENT_RESULT,
                    new PaymentResultDTO(null, false, "Yêu cầu thanh toán không hợp lệ.")));
            return;
        }

        // Ủy quyền xử lý và phản hồi kết quả.
        PaymentResultDTO result =
                auctionManager.processPayment(request.auctionId(), user.getId());
        send(new NetworkMessage(NetworkMessage.PAYMENT_RESULT, result));
    }

    private void sendCreateAuctionResult(
            String responseType,
            ProductResultDTO result) {
        send(new NetworkMessage(responseType, result));
    }

    @Override
    public void close() {
        open = false;
        try {
            socket.close();
        } catch (IOException exception) {
            LOGGER.log(
                    System.Logger.Level.DEBUG,
                    "Không thể đóng socket client.",
                    exception);
        }
        closeStreams();
    }

    private void closeStreams() {
        BufferedReader currentInput;
        BufferedWriter currentOutput;
        synchronized (writeLock) {
            currentInput = input;
            currentOutput = output;
            input = null;
            output = null;
        }

        try {
            if (currentInput != null) {
                currentInput.close();
            }
        } catch (IOException exception) {
            LOGGER.log(
                    System.Logger.Level.DEBUG,
                    "Không thể đóng input stream.",
                    exception);
        }

        try {
            if (currentOutput != null) {
                currentOutput.close();
            }
        } catch (IOException exception) {
            LOGGER.log(
                    System.Logger.Level.DEBUG,
                    "Không thể đóng output stream.",
                    exception);
        }
    }
}
