package com.auction.app.client.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.PaymentRequestDTO;
import com.auction.app.common.dto.PaymentResultDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.ProductUpdateDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Phiên kết nối dùng chung cho các màn hình JavaFX.
 */
public final class ClientSession {

    private static final ClientSession INSTANCE = new ClientSession();

    private final ClientNetwork network = new ClientNetwork();
    private final ArrayDeque<PendingRequest> pendingRequests = new ArrayDeque<>();
    private volatile Consumer<LoginResultDTO> loginConsumer;
    private volatile Consumer<RegisterResultDTO> registerConsumer;
    private volatile Consumer<List<AuctionDTO>> auctionConsumer;
    private volatile Runnable auctionRefreshConsumer;
    private volatile Consumer<AuctionDetailDTO> auctionDetailConsumer;
    private volatile Consumer<BidDTO> bidConsumer;
    private volatile Consumer<BidDTO> bidResultConsumer;
    private volatile Consumer<AuctionEndDTO> auctionEndConsumer;
    private volatile Consumer<List<ProductDetailDTO>> productListConsumer;
    private volatile Consumer<ProductResultDTO> productResultConsumer;
    private volatile Consumer<ProductResultDTO> createAuctionConsumer;
    private volatile Consumer<List<UserSummaryDTO>> userListConsumer;
    private volatile Consumer<RegisterResultDTO> adminActionConsumer;
    private volatile Consumer<PaymentResultDTO> onPaymentSuccess;
    private volatile Consumer<String> onPaymentError;

    private volatile String currentUserId;
    private volatile String currentUserRole;
    private volatile String currentUsername;
    private volatile String pendingLoginUsername;

    private ClientSession() {
        network.setMessageListener(this::handleMessage);
        network.setDisconnectListener(this::handleError);
    }

    public static ClientSession getInstance() {
        return INSTANCE;
    }

    public String getCurrentUserId() {
        return currentUserId;
    }

    public String getCurrentUserRole() {
        return currentUserRole;
    }

    public String getCurrentUsername() {
        return currentUsername;
    }

    // Hàm kết nối tự động dò tìm cấu hình máy chủ theo thứ tự ưu tiên:
    // Tham số dòng lệnh JVM (-D) -> Tệp cấu hình ngoài (server.properties) -> Giá trị mặc định (localhost:5050).
    public void connect() throws IOException {
        // Chỉ thực hiện kết nối nếu tầng mạng bên dưới (network) chưa ở trạng thái kết nối.
        if (!network.isConnected()) {
            // 1. Ưu tiên cao nhất: Đọc cấu hình từ JVM System Properties.
            String host = System.getProperty("auction.server.host");
            int port = Integer.parseInt(
                    System.getProperty("auction.server.port", "5050"));

            // 2. Ưu tiên thứ hai:
            // Nếu chưa truyền tham số JVM và có tồn tại tệp "server.properties" ở thư mục gốc, đọc cấu hình từ tệp này.
            Path configPath = Path.of("server.properties");
            if ((host == null || host.isBlank()) && Files.exists(configPath)) {
                Properties props = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    props.load(in);
                    String configuredHost = props.getProperty("host");
                    if (configuredHost != null && !configuredHost.isBlank()) {
                        host = configuredHost.trim();
                    }
                    String configuredPort = props.getProperty("port");
                    if (configuredPort != null && !configuredPort.isBlank()) {
                        port = Integer.parseInt(configuredPort.trim());
                    }
                }
            }

            // 3. Giá trị dự phòng (Fallback):
            // Nếu cả 2 nguồn trên đều không cấu hình host, mặc định kết nối về máy cục bộ "localhost".
            if (host == null || host.isBlank()) {
                host = "localhost";
            }
            // Ủy quyền cho tầng mạng thực hiện kết nối TCP Socket thực sự với cặp (host, port) đã xác định.
            network.connect(host, port);
        }
    }

    // Gửi yêu cầu đăng nhập lên Server:
    // lưu lại callback nhận kết quả, ghi nhớ tên đăng nhập đang chờ xác thực và gửi gói tin LOGIN qua Socket.
    public void login(
            String username,
            String password,
            Consumer<LoginResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.loginConsumer = resultConsumer;
        this.pendingLoginUsername = username;
        sendRequest(
                new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO(username, password)),
                NetworkMessage.LOGIN_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu đăng ký tài khoản mới lên Server:
    // lưu callback nhận phản hồi và gửi gói tin REGISTER qua Socket.
    public void register(
            RegisterRequestDTO request,
            Consumer<RegisterResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.registerConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.REGISTER, request),
                NetworkMessage.REGISTER_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu lấy danh sách toàn bộ các phiên đấu giá hiện có trên hệ thống
    public void requestAuctions(
            Consumer<List<AuctionDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.auctionConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.AUCTION_LIST, "REQUEST"),
                NetworkMessage.AUCTION_LIST,
                errorConsumer);
    }

    // Gửi yêu cầu lấy thông tin chi tiết của một phiên đấu giá theo mã auctionId.
    public void requestAuctionDetail(
            String auctionId,
            Consumer<AuctionDetailDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.auctionDetailConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.AUCTION_DETAIL, auctionId),
                NetworkMessage.AUCTION_DETAIL_RESULT,
                errorConsumer);
    }

    // Phiên bản đặt giá rút gọn (Fire-and-forget cho kết quả trả về trực tiếp):
    // chỉ quan tâm bắt lỗi (errorConsumer), còn kết quả thành công sẽ nhận qua luồng Broadcast chung của phòng đấu giá.
    public void placeBid(
            String auctionId,
            String bidderId,
            double amount,
            Consumer<String> errorConsumer) throws IOException {
        // Ủy quyền sang hàm đầy đủ placeBidWithResult với tham số resultConsumer = null.
        placeBidWithResult(auctionId, bidderId, amount, null, errorConsumer);
    }

    // Phiên bản đặt giá đầy đủ:
    // đăng ký callback nhận trực tiếp đối tượng BidDTO
    // vừa tạo (BID_RESULT) phục vụ cho cơ chế CompletableFuture trong AuctionGateway.
    public void placeBidWithResult(
            String auctionId,
            String bidderId,
            double amount,
            Consumer<BidDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.bidResultConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(
                        NetworkMessage.PLACE_BID,
                        new BidRequestDTO(auctionId, bidderId, amount)),
                NetworkMessage.BID_RESULT,
                errorConsumer);
    }

    public void setBidConsumer(Consumer<BidDTO> consumer) {
        bidConsumer = consumer;
    }

    public void setAuctionEndConsumer(Consumer<AuctionEndDTO> consumer) {
        auctionEndConsumer = consumer;
    }

    // Đăng ký callback khi server phát broadcast AUCTION_LIST("REFRESH") (tạo/hủy/gia hạn phiên).
    public void setAuctionRefreshConsumer(Runnable consumer) {
        auctionRefreshConsumer = consumer;
    }

    public void disconnect() {
        network.disconnect();
        failAllPending("Kết nối tới máy chủ đã bị đóng.");
    }

    // Bộ định tuyến gói tin trung tâm (Central Message Dispatcher) chạy trên luồng lắng nghe mạng:
    // phân loại mọi NetworkMessage từ Server gửi về,
    // đối soát hàng đợi chờ (pendingRequests)
    // và kích hoạt callback tương ứng cho tầng giao diện.
    private void handleMessage(NetworkMessage message) {
        switch (message.getType()) {
            // 1. Phản hồi đăng nhập:
            // giải phóng trạng thái chờ,
            // cập nhật thông tin phiên làm việc (ID, Role, Username) nếu thành công hoặc xóa sạch nếu thất bại,
            // sau đó gọi loginConsumer.
            case NetworkMessage.LOGIN_RESULT -> {
                if (message.getPayload() instanceof LoginResultDTO result) {
                    completePending(NetworkMessage.LOGIN_RESULT);
                    if (result.success()) {
                        this.currentUserId = result.userId();
                        this.currentUserRole = result.role();
                        this.currentUsername = pendingLoginUsername;
                    } else {
                        this.currentUserId = null;
                        this.currentUserRole = null;
                        this.currentUsername = null;
                    }
                    pendingLoginUsername = null;
                    Consumer<LoginResultDTO> consumer = loginConsumer;
                    loginConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                } else {
                    failPending(NetworkMessage.LOGIN_RESULT, "Phản hồi đăng nhập không hợp lệ.");
                }
            }

            // 2. Phản hồi đăng ký tài khoản mới:
            // chốt tác vụ REGISTER_RESULT và truyền kết quả về cho giao diện đăng ký.
            case NetworkMessage.REGISTER_RESULT -> {
                if (message.getPayload() instanceof RegisterResultDTO result) {
                    completePending(NetworkMessage.REGISTER_RESULT);
                    Consumer<RegisterResultDTO> consumer = registerConsumer;
                    registerConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                } else {
                    failPending(NetworkMessage.REGISTER_RESULT, "Phản hồi đăng ký không hợp lệ.");
                }
            }

            // 3. Xử lý gói tin AUCTION_LIST với 2 vai trò tách biệt:
            case NetworkMessage.AUCTION_LIST -> {
                // Nhánh A - Sự kiện Broadcast "REFRESH" chủ động đẩy từ Server (khi có phiên mới mở/đóng):
                // chỉ kích hoạt làm mới UI, KHÔNG chạm vào pendingRequests.
                if (message.getPayload() instanceof String signal && "REFRESH".equals(signal)) {
                    Runnable consumer = auctionRefreshConsumer;
                    if (consumer != null) {
                        consumer.run();
                    }
                } else if (message.getPayload() instanceof List<?> values) {
                    // Nhánh B - Phản hồi danh sách phiên đấu giá cho yêu cầu AUCTION_LIST("REQUEST").
                    completePending(NetworkMessage.AUCTION_LIST);
                    List<AuctionDTO> auctions = values.stream()
                            .filter(AuctionDTO.class::isInstance)
                            .map(AuctionDTO.class::cast)
                            .toList();
                    Consumer<List<AuctionDTO>> consumer = auctionConsumer;
                    auctionConsumer = null;
                    if (consumer != null) {
                        consumer.accept(auctions);
                    }
                } else {
                    failPending(NetworkMessage.AUCTION_LIST, "Phản hồi danh sách phiên không hợp lệ.");
                }
            }

            // 4. Phản hồi chi tiết một phiên đấu giá cụ thể (AuctionDetailDTO).
            case NetworkMessage.AUCTION_DETAIL_RESULT -> {
                if (message.getPayload() instanceof AuctionDetailDTO result) {
                    completePending(NetworkMessage.AUCTION_DETAIL_RESULT);
                    Consumer<AuctionDetailDTO> consumer = auctionDetailConsumer;
                    auctionDetailConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                } else {
                    failPending(NetworkMessage.AUCTION_DETAIL_RESULT, "Phản hồi chi tiết phiên không hợp lệ.");
                }
            }

            // 5. Gói tin báo lỗi chung từ Server: lấy yêu cầu đang chờ tiếp theo trong hàng đợi và báo lỗi cho nó.
            case NetworkMessage.ERROR -> failNextPending(String.valueOf(message.getPayload()));

            // 6. Sự kiện Broadcast thời gian thực (NEW_BID):
            // giữ nguyên bidConsumer để tiếp tục hứng mọi lượt đặt giá tiếp theo trong suốt thời gian mở phòng đấu giá.
            case NetworkMessage.NEW_BID -> {
                if (message.getPayload() instanceof BidDTO bid
                        && bidConsumer != null) {
                    bidConsumer.accept(bid);
                }
            }

            // 7. Phản hồi trực tiếp cho chính lượt đặt giá vừa gửi của người dùng .
            case NetworkMessage.BID_RESULT -> {
                if (message.getPayload() instanceof BidDTO bid) {
                    completePending(NetworkMessage.BID_RESULT);
                    Consumer<BidDTO> consumer = bidResultConsumer;
                    bidResultConsumer = null;
                    if (consumer != null) {
                        consumer.accept(bid);
                    }
                }
            }

            // 8. Sự kiện Broadcast khi phiên đấu giá kết thúc (AUCTION_ENDED):
            // thông báo người thắng cuộc và đóng trạng thái đặt giá trên giao diện.
            case NetworkMessage.AUCTION_ENDED -> {
                if (message.getPayload() instanceof AuctionEndDTO result
                        && auctionEndConsumer != null) {
                    auctionEndConsumer.accept(result);
                }
            }

            // 9. Phản hồi danh sách sản phẩm của người bán (Seller) với cơ chế lọc kiểu an toàn bằng Stream API.
            case NetworkMessage.PRODUCT_LIST_RESULT -> {
                if (message.getPayload() instanceof List<?> values) {
                    completePending(NetworkMessage.PRODUCT_LIST_RESULT);
                    List<ProductDetailDTO> products = values.stream()
                            .filter(ProductDetailDTO.class::isInstance)
                            .map(ProductDetailDTO.class::cast)
                            .toList();
                    Consumer<List<ProductDetailDTO>> consumer = productListConsumer;
                    productListConsumer = null;
                    if (consumer != null) {
                        consumer.accept(products);
                    }
                } else {
                    failPending(NetworkMessage.PRODUCT_LIST_RESULT, "Phản hồi danh sách sản phẩm không hợp lệ.");
                }
            }

            // 10. Gộp chung xử lý kết quả thêm/sửa/xóa sản phẩm (PRODUCT_RESULT)
            // và hủy phiên đấu giá (AUCTION_CANCEL_RESULT)
            // vì dùng chung ProductResultDTO và productResultConsumer.
            case NetworkMessage.PRODUCT_RESULT, NetworkMessage.AUCTION_CANCEL_RESULT -> {
                if (message.getPayload() instanceof ProductResultDTO result) {
                    completePending(message.getType());
                    Consumer<ProductResultDTO> consumer = productResultConsumer;
                    productResultConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                } else {
                    failPending(message.getType(), "Phản hồi thao tác sản phẩm không hợp lệ.");
                }
            }

            // 11. Phản hồi kết quả mở phiên đấu giá mới từ Seller.
            case NetworkMessage.CREATE_AUCTION_RESULT -> {
                if (message.getPayload() instanceof ProductResultDTO result) {
                    completePending(NetworkMessage.CREATE_AUCTION_RESULT);
                    Consumer<ProductResultDTO> consumer = createAuctionConsumer;
                    createAuctionConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                } else {
                    failPending(NetworkMessage.CREATE_AUCTION_RESULT, "Phản hồi tạo phiên đấu giá không hợp lệ.");
                }
            }
            // 12. Nhận danh sách tài khoản tóm tắt (UserSummaryDTO) cho màn hình quản trị của Admin.
            case NetworkMessage.USER_LIST_RESULT -> {
                if (message.getPayload() instanceof List<?> values) {
                    completePending(NetworkMessage.USER_LIST_RESULT);
                    List<UserSummaryDTO> users = values.stream()
                            .filter(UserSummaryDTO.class::isInstance)
                            .map(UserSummaryDTO.class::cast)
                            .toList();
                    Consumer<List<UserSummaryDTO>> consumer = userListConsumer;
                    userListConsumer = null;
                    if (consumer != null) {
                        consumer.accept(users);
                    }
                } else {
                    failPending(NetworkMessage.USER_LIST_RESULT, "Phản hồi danh sách tài khoản không hợp lệ.");
                }
            }

            // 13. Phản hồi thao tác khóa hoặc mở khóa tài khoản từ Admin.
            case NetworkMessage.USER_LOCK_RESULT, NetworkMessage.USER_UNLOCK_RESULT -> {
                if (message.getPayload() instanceof RegisterResultDTO result) {
                    completePending(message.getType());
                    Consumer<RegisterResultDTO> consumer = adminActionConsumer;
                    adminActionConsumer = null;
                    if (consumer != null) {
                        consumer.accept(result);
                    }
                }
            }

            // 14. Phản hồi giao dịch thanh toán:
            // phân nhánh rõ ràng giữa callback thành công (onPaymentSuccess) và thất bại (onPaymentError),
            // đồng thời dọn sạch cả hai sau khi xử lý.
            case NetworkMessage.PAYMENT_RESULT -> {
                if (message.getPayload() instanceof PaymentResultDTO result) {
                    completePending(NetworkMessage.PAYMENT_RESULT);
                    if (result.success() && onPaymentSuccess != null) {
                        Consumer<PaymentResultDTO> consumer = onPaymentSuccess;
                        onPaymentSuccess = null;
                        onPaymentError = null;
                        consumer.accept(result);
                    } else if (!result.success() && onPaymentError != null) {
                        Consumer<String> consumer = onPaymentError;
                        onPaymentSuccess = null;
                        onPaymentError = null;
                        consumer.accept(result.message());
                    } else {
                        onPaymentSuccess = null;
                        onPaymentError = null;
                    }
                }
            }

            // 15. Bắt mọi loại gói tin lạ không nằm trong giao thức đã định nghĩa.
            default -> handleError("Server trả về message không được hỗ trợ.");
        }
    }

    // Xử lý lỗi nghiêm trọng ở tầng kết nối (như rớt mạng, gói tin sai định dạng toàn cục):
    // đánh dấu thất bại cho toàn bộ các yêu cầu đang chờ phản hồi.
    private void handleError(String message) {
        failAllPending(message);
    }

    // Nạp chồng hàm sendRequest cho trường hợp phổ biến:
    // một yêu cầu chỉ mong đợi duy nhất một loại gói tin phản hồi (Set.of(expectedResponse)).
    private void sendRequest(
            NetworkMessage message,
            String expectedResponse,
            Consumer<String> errorConsumer) throws IOException {
        sendRequest(message, Set.of(expectedResponse), errorConsumer);
    }

    // Gửi gói tin yêu cầu lên Server kèm theo cơ chế theo dõi hàng đợi chờ (PendingRequest)
    // và tự động hoàn tác (rollback) nếu gửi thất bại.
    private void sendRequest(
            NetworkMessage message,
            Set<String> expectedResponses,
            Consumer<String> errorConsumer) throws IOException {
        // 1. Đóng gói tập các mã phản hồi kỳ vọng và callback báo lỗi vào một bản ghi PendingRequest,
        // sau đó đưa vào hàng đợi chờ trước khi gửi.
        PendingRequest pending = new PendingRequest(expectedResponses, errorConsumer);
        addPending(pending);
        try {
            // 2. Đảm bảo kết nối Socket đã sẵn sàng (tự động kết nối lại nếu chưa mở)
            // và đẩy gói tin JSON xuống luồng mạng.
            connect();
            network.sendMessage(message);
        } catch (IOException exception) {
            // 3. Rollback ngay lập tức nếu quá trình kết nối hoặc ghi Socket ném lỗi:
            // gỡ khỏi hàng đợi chờ và dọn sạch callback để tránh rò rỉ bộ nhớ.
            removePending(pending);
            clearCallbacksFor(pending.expectedResponses());
            throw exception;
        }
    }

    // Thêm một yêu cầu đang chờ phản hồi vào cuối hàng đợi (FIFO), đồng bộ hóa đa luồng bằng từ khóa synchronized.
    private synchronized void addPending(PendingRequest pending) {
        pendingRequests.addLast(pending);
    }

    // Xóa một yêu cầu cụ thể khỏi hàng đợi chờ (thường dùng khi gửi gói tin bị lỗi ngay từ phía Client).
    private synchronized void removePending(PendingRequest pending) {
        pendingRequests.remove(pending);
    }

    // Xác nhận yêu cầu tương ứng với loại gói tin phản hồi (responseType) đã hoàn tất:
    // tìm phần tử khớp đầu tiên trong hàng đợi và gỡ bỏ an toàn qua Iterator.
    private synchronized void completePending(String responseType) {
        Iterator<PendingRequest> iterator = pendingRequests.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expectedResponses().contains(responseType)) {
                iterator.remove();
                return;
            }
        }
    }

    // Xử lý khi Server trả về gói tin lỗi chung (NetworkMessage.ERROR):
    // lấy yêu cầu lâu nhất ở đầu hàng đợi (pollFirst), dọn callback và kích hoạt báo lỗi.
    private void failNextPending(String message) {
        PendingRequest pending;
        synchronized (this) {
            pending = pendingRequests.pollFirst();
        }
        if (pending == null) {
            return;
        }
        clearCallbacksFor(pending.expectedResponses());
        if (pending.errorConsumer() != null) {
            pending.errorConsumer().accept(message);
        }
    }

    // Báo lỗi cho một loại yêu cầu cụ thể (VD khi gói tin phản hồi nhận về bị sai kiểu dữ liệu/payload không hợp lệ).
    private void failPending(String responseType, String message) {
        PendingRequest pending = null;
        synchronized (this) {
            Iterator<PendingRequest> iterator = pendingRequests.iterator();
            while (iterator.hasNext()) {
                PendingRequest request = iterator.next();
                if (request.expectedResponses().contains(responseType)) {
                    pending = request;
                    iterator.remove();
                    break;
                }
            }
        }
        if (pending != null) {
            // Tìm thấy yêu cầu tương ứng: dọn callback và báo lỗi riêng cho đúng yêu cầu đó.
            clearCallbacksFor(pending.expectedResponses());
            if (pending.errorConsumer() != null) {
                pending.errorConsumer().accept(message);
            }
        } else {
            // Không tìm thấy yêu cầu khớp (trạng thái bất đồng bộ bị lệch):
            // nâng cấp thành lỗi toàn cục cho toàn bộ hàng đợi.
            handleError(message);
        }
    }

    // Hủy toàn bộ các yêu cầu đang chờ phản hồi khi xảy ra sự cố nghiêm trọng :
    // dọn sạch hàng đợi, xóa mọi callback/phiên đăng nhập
    // và thông báo lỗi duy nhất một lần tới từng listener liên quan.
    private void failAllPending(String message) {
        List<PendingRequest> pending;
        // 1. Khóa ngắn (synchronized) chỉ để sao chép bất biến (List.copyOf) danh sách các yêu cầu đang chờ
        // và làm rỗng hàng đợi gốc.
        synchronized (this) {
            pending = List.copyOf(pendingRequests);
            pendingRequests.clear();
        }
        // 2. Xóa sạch toàn bộ các callback đăng ký nhận dữ liệu và thông tin tài khoản hiện tại của phiên làm việc.
        clearAllCallbacks();
        // 3. Dùng LinkedHashSet để lọc trùng lặp các errorConsumer (giữ nguyên thứ tự phát sinh),
        // tránh việc một giao diện nhận cùng lúc nhiều thông báo lỗi giống hệt nhau khi rớt mạng.
        Set<Consumer<String>> notified = new LinkedHashSet<>();
        for (PendingRequest request : pending) {
            if (request.errorConsumer() != null) {
                notified.add(request.errorConsumer());
            }
        }
        // 4. Kích hoạt thông báo lỗi ở bên ngoài khối synchronized để tránh nguy cơ Deadlock.
        notified.forEach(consumer -> consumer.accept(message));
    }

    // Dọn dẹp chọn lọc các callback tương ứng với tập mã phản hồi (responseTypes) của một yêu cầu cụ thể
    // khi yêu cầu đó hoàn tất hoặc thất bại đơn lẻ, giữ nguyên các listener khác (như Broadcast phòng đấu giá).
    private void clearCallbacksFor(Set<String> responseTypes) {
        if (responseTypes.contains(NetworkMessage.LOGIN_RESULT)) {
            loginConsumer = null;
            pendingLoginUsername = null;
        }
        if (responseTypes.contains(NetworkMessage.REGISTER_RESULT)) {
            registerConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.AUCTION_LIST)) {
            auctionConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.AUCTION_DETAIL_RESULT)) {
            auctionDetailConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.BID_RESULT)) {
            bidResultConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.PRODUCT_LIST_RESULT)) {
            productListConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.PRODUCT_RESULT)
                || responseTypes.contains(NetworkMessage.AUCTION_CANCEL_RESULT)) {
            productResultConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.CREATE_AUCTION_RESULT)) {
            createAuctionConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.USER_LIST_RESULT)) {
            userListConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.USER_LOCK_RESULT)
                || responseTypes.contains(NetworkMessage.USER_UNLOCK_RESULT)) {
            adminActionConsumer = null;
        }
        if (responseTypes.contains(NetworkMessage.PAYMENT_RESULT)) {
            onPaymentSuccess = null;
            onPaymentError = null;
        }
    }

    // Xóa toàn bộ callback và thông tin định danh phiên khi ngắt kết nối hoặc lỗi nghiêm trọng.
    private void clearAllCallbacks() {
        loginConsumer = null;
        registerConsumer = null;
        auctionConsumer = null;
        auctionRefreshConsumer = null;
        auctionDetailConsumer = null;
        bidConsumer = null;
        bidResultConsumer = null;
        auctionEndConsumer = null;
        productListConsumer = null;
        productResultConsumer = null;
        createAuctionConsumer = null;
        userListConsumer = null;
        adminActionConsumer = null;
        onPaymentSuccess = null;
        onPaymentError = null;
        pendingLoginUsername = null;
        currentUserId = null;
        currentUserRole = null;
        currentUsername = null;
    }

    // Bản ghi nội bộ bất biến dùng để theo dõi từng yêu cầu đang chờ phản hồi trong hàng đợi pendingRequests,
    // lưu tập các mã gói tin phản hồi hợp lệ và callback báo lỗi tương ứng.
    private record PendingRequest(
            Set<String> expectedResponses,
            Consumer<String> errorConsumer) {
    }

    // Gửi yêu cầu lấy danh sách toàn bộ sản phẩm thuộc quyền quản lý của người bán (Seller) hiện tại.
    public void requestSellerProducts(
            Consumer<List<ProductDetailDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        // 1. Đăng ký callback nhận danh sách ProductDetailDTO khi Server trả về gói tin PRODUCT_LIST_RESULT.
        this.productListConsumer = resultConsumer;
        // 2. Gửi gói tin loại PRODUCT_LIST với payload rỗng ""
        // (do Server tự xác định người bán thông qua phiên đăng nhập của Socket này).
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_LIST, ""),
                NetworkMessage.PRODUCT_LIST_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu thêm mới một sản phẩm lên hệ thống từ phía người bán.
    public void createProduct(
            ProductInputDTO input,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        // 1. Đăng ký callback nhận kết quả thao tác sản phẩm (ProductResultDTO).
        this.productResultConsumer = resultConsumer;
        // 2. Đóng gói dữ liệu đầu vào ProductInputDTO vào gói tin PRODUCT_CREATE và chờ phản hồi PRODUCT_RESULT.
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_CREATE, input),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu cập nhật thông tin một sản phẩm đã có trên hệ thống.
    public void updateProduct(
            ProductUpdateDTO update,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        // 1. Dùng chung productResultConsumer vì kết quả cập nhật cũng trả về đối tượng ProductResultDTO.
        this.productResultConsumer = resultConsumer;
        // 2. Gửi gói tin PRODUCT_UPDATE kèm đối tượng ProductUpdateDTO và chờ phản hồi PRODUCT_RESULT.
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_UPDATE, update),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu xóa một sản phẩm khỏi hệ thống dựa trên mã định danh productId.
    public void deleteProduct(
            String productId,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        // 1. Dùng chung productResultConsumer để hứng kết quả xóa từ Server.
        this.productResultConsumer = resultConsumer;
        // 2. Gửi gói tin PRODUCT_DELETE chứa chuỗi productId và chờ phản hồi PRODUCT_RESULT.
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_DELETE, productId),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    // Gửi yêu cầu mở một phiên đấu giá mới cho sản phẩm đã chọn.
    public void createAuction(
            CreateAuctionRequestDTO request,
            Consumer<ProductResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        // 1. Tách riêng callback createAuctionConsumer (thay vì dùng chung productResultConsumer)
        // để phân biệt rạch ròi luồng tạo phiên đấu giá với luồng CRUD sản phẩm.
        this.createAuctionConsumer = onSuccess;
        // 2. Gửi gói tin CREATE_AUCTION kèm CreateAuctionRequestDTO và chờ phản hồi CREATE_AUCTION_RESULT.
        sendRequest(
                new NetworkMessage(NetworkMessage.CREATE_AUCTION, request),
                NetworkMessage.CREATE_AUCTION_RESULT,
                onError);
    }

    /**
     * Gửi yêu cầu thanh toán phiên đấu giá lên server.
     *
     * @param auctionId ID phiên đấu giá cần thanh toán
     * @param onSuccess callback nhận kết quả khi thanh toán thành công
     * @param onError   callback nhận thông báo lỗi khi thanh toán thất bại
     * @throws IOException nếu xảy ra lỗi gửi thông điệp qua socket
     */
    public void payAuction(
            String auctionId,
            Consumer<PaymentResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        this.onPaymentSuccess = onSuccess;
        this.onPaymentError = onError;
        sendRequest(
                new NetworkMessage(
                        NetworkMessage.PAYMENT_REQUEST,
                        new PaymentRequestDTO(auctionId)),
                NetworkMessage.PAYMENT_RESULT,
                onError);
    }

    // Gửi yêu cầu lấy toàn bộ danh sách tài khoản (chỉ dành cho Admin).
    public void requestUsers(
            Consumer<List<UserSummaryDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        requestUsers("REQUEST", resultConsumer, errorConsumer);
    }

    // Gửi yêu cầu tìm kiếm/lọc danh sách tài khoản theo từ khóa (chuỗi rỗng gửi "REQUEST" để lấy tất cả).
    public void requestUsers(
            String query,
            Consumer<List<UserSummaryDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.userListConsumer = resultConsumer;
        String payload = query == null || query.isBlank() ? "REQUEST" : query.trim();
        sendRequest(
                new NetworkMessage(NetworkMessage.USER_LIST, payload),
                NetworkMessage.USER_LIST_RESULT,
                errorConsumer);
    }

    public void lockUser(
            String username,
            Consumer<RegisterResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        this.adminActionConsumer = onSuccess;
        sendRequest(
                new NetworkMessage(NetworkMessage.USER_LOCK, username),
                NetworkMessage.USER_LOCK_RESULT,
                onError);
    }

    public void unlockUser(
            String username,
            Consumer<RegisterResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        this.adminActionConsumer = onSuccess;
        sendRequest(
                new NetworkMessage(NetworkMessage.USER_UNLOCK, username),
                NetworkMessage.USER_UNLOCK_RESULT,
                onError);
    }

    public void cancelAuction(
            String auctionId,
            Consumer<ProductResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        this.productResultConsumer = onSuccess;
        sendRequest(
                new NetworkMessage(NetworkMessage.AUCTION_CANCEL, auctionId),
                NetworkMessage.AUCTION_CANCEL_RESULT,
                onError);
    }
}
