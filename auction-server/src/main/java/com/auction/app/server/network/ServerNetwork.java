package com.auction.app.server.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.UserSummaryDTO;
import com.auction.app.common.exception.AuctionClosedException;
import com.auction.app.common.exception.InvalidBidException;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Artifact;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.product.Vehicle;
import com.auction.app.common.model.user.User;
import com.auction.app.common.observer.Observer;
import com.auction.app.server.service.AccountService;
import com.auction.app.server.service.AuctionManager;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Cổng mạng của server, chịu trách nhiệm nhận kết nối và chuyển tiếp message.
 */
public final class ServerNetwork implements AutoCloseable {

    private static final System.Logger LOGGER =
            System.getLogger(ServerNetwork.class.getName());

    private final int requestedPort;
    private final AuctionManager auctionManager;
    private final MessageDispatcher dispatcher;
    private final ProductCatalogHandler productCatalogHandler;
    private final AccountService accountService;
    private final Consumer<Auction> auctionCreator;
    private final ExecutorService clientExecutor;
    private final Set<ClientHandler> clients = ConcurrentHashMap.newKeySet();
    private final Observer networkObserver = this::broadcast;

    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private Thread acceptThread;

    /**
     * Tạo server dùng các service mặc định của ứng dụng.
     *
     * @param port cổng lắng nghe, hoặc 0 để hệ điều hành cấp cổng trống
     */

    public ServerNetwork(int port) {
        this(port, AuctionManager.getInstance(), new AccountService());
    }

    /**
     * Constructor cho ứng dụng và kiểm thử có thể cung cấp manager riêng.
     *
     * @param port cổng lắng nghe
     * @param auctionManager manager xử lý nghiệp vụ đấu giá
     */
    public ServerNetwork(int port, AuctionManager auctionManager) {
        this(port, auctionManager, new AccountService());
    }

    private ServerNetwork(
            int port,
            AuctionManager auctionManager,
            AccountService accountService) {
        this(
                port,
                auctionManager,
                new AccountHandler(accountService),
                new ProductCatalogHandler(new ConcurrentHashMap<>(), () -> {
                }),
                accountService);
    }

    public ServerNetwork(
            int port,
            AuctionManager auctionManager,
            AccountHandler accountHandler,
            AccountService accountService) {
        this(
                port,
                auctionManager,
                accountHandler,
                new ProductCatalogHandler(new ConcurrentHashMap<>(), () -> {
                }),
                accountService);
    }

    /**
     * Constructor cung cấp đầy đủ các handler nghiệp vụ.
     *
     * @param port cổng lắng nghe
     * @param auctionManager manager xử lý nghiệp vụ đấu giá
     * @param accountHandler handler xử lý tài khoản
     * @param productCatalogHandler handler xử lý sản phẩm
     */
    public ServerNetwork(
            int port,
            AuctionManager auctionManager,
            AccountHandler accountHandler,
            ProductCatalogHandler productCatalogHandler,
            AccountService accountService) {
        this(port, auctionManager, accountHandler, productCatalogHandler, accountService,
                auctionManager::createAuction);
    }

    /** Nhận thao tác mở phiên đã được cấu hình lưu trữ từ ServerLauncher. */
    public ServerNetwork(
            int port,
            AuctionManager auctionManager,
            AccountHandler accountHandler,
            ProductCatalogHandler productCatalogHandler,
            AccountService accountService,
            Consumer<Auction> auctionCreator) {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException(
                    "Cổng phải nằm trong khoảng 0-65535.");
        }

        this.requestedPort = port;
        this.auctionManager =
                Objects.requireNonNull(auctionManager, "auctionManager");
        AccountHandler checkedAccountHandler =
                Objects.requireNonNull(accountHandler, "accountHandler");
        this.productCatalogHandler =
                Objects.requireNonNull(productCatalogHandler, "productCatalogHandler");
        this.accountService = Objects.requireNonNull(accountService, "accountService");
        this.auctionCreator = Objects.requireNonNull(auctionCreator, "auctionCreator");

        this.dispatcher = new MessageDispatcher();
        dispatcher.register(NetworkMessage.LOGIN, checkedAccountHandler::handle);
        dispatcher.register(NetworkMessage.REGISTER, checkedAccountHandler::handle);
        dispatcher.register(NetworkMessage.USER_LIST, this::handleUserList);
        dispatcher.register(NetworkMessage.USER_LOCK, checkedAccountHandler::handle);
        dispatcher.register(NetworkMessage.USER_UNLOCK, checkedAccountHandler::handle);
        dispatcher.register(NetworkMessage.AUCTION_LIST, this::handleAuctionList);
        dispatcher.register(NetworkMessage.AUCTION_DETAIL, this::handleAuctionDetail);
        dispatcher.register(NetworkMessage.AUCTION_CANCEL, this::handleCancelAuction);
        dispatcher.register(NetworkMessage.PLACE_BID, this::handlePlaceBid);

        this.clientExecutor = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "auction-client-handler");
            thread.setDaemon(true);
            return thread;
        });

        this.auctionManager.registerObserver(networkObserver);
    }

    /**
     * Khởi động accept loop không chặn luồng gọi.
     *
     * @throws IOException nếu không bind được cổng
     */
    public synchronized void start() throws IOException {
        if (running) {
            return;
        }

        ServerSocket socket = new ServerSocket(requestedPort);
        serverSocket = socket;
        running = true;

        acceptThread = new Thread(this::acceptLoop, "auction-server-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    /**
     * Trả về cổng thực tế sau khi server đã start.
     *
     * @return cổng đang lắng nghe hoặc -1 nếu server chưa chạy
     */
    public int getPort() {
        ServerSocket socket = serverSocket;
        return socket == null ? -1 : socket.getLocalPort();
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(
                        socket,
                        dispatcher,
                        auctionManager,
                        productCatalogHandler,
                        this::removeClient,
                        this::addClient,
                        accountService,
                        auctionCreator);
                clientExecutor.execute(handler);
            } catch (IOException exception) {
                if (running) {
                    LOGGER.log(
                            System.Logger.Level.WARNING,
                            "Không thể nhận kết nối client.",
                            exception);
                }
            }
        }
    }

    private void addClient(ClientHandler handler) {
        clients.add(handler);
    }

    private void removeClient(ClientHandler handler) {
        clients.remove(handler);
    }

    /**
     * Đăng ký route mới trước khi server chạy.
     *
     * @param type loại message yêu cầu
     * @param handler hàm xử lý message
     */
    public synchronized void registerHandler(
            String type,
            Function<NetworkMessage, NetworkMessage> handler) {
        if (running) {
            throw new IllegalStateException(
                    "Không thể đăng ký route sau khi server đã chạy.");
        }
        dispatcher.register(type, handler);
    }

    /**
     * Thay route mặc định trước khi server chạy.
     *
     * @param type loại message yêu cầu
     * @param handler hàm xử lý message
     */
    public synchronized void replaceHandler(
            String type,
            Function<NetworkMessage, NetworkMessage> handler) {
        if (running) {
            throw new IllegalStateException(
                    "Không thể thay route sau khi server đã chạy.");
        }
        dispatcher.replace(type, handler);
    }

    private NetworkMessage handleUserList(NetworkMessage request) {
        String rawFilter = request.getPayload() instanceof String str ? str.trim() : "";
        String filter = "REQUEST".equalsIgnoreCase(rawFilter)
                ? "" : rawFilter.toLowerCase(Locale.ROOT);
        ArrayList<UserSummaryDTO> users = new ArrayList<>();
        accountService.getAllUsers().values().stream()
                .sorted(Comparator.comparing(User::getUsername, String.CASE_INSENSITIVE_ORDER))
                .filter(user -> filter.isEmpty()
                        || user.getUsername().toLowerCase(Locale.ROOT).contains(filter)
                        || user.getEmail().toLowerCase(Locale.ROOT).contains(filter)
                        || user.getId().toLowerCase(Locale.ROOT).contains(filter))
                .forEach(user -> users.add(new UserSummaryDTO(
                        user.getId(),
                        user.getUsername(),
                        user.getEmail(),
                        user.getRole(),
                        user.isActive())));
        return new NetworkMessage(NetworkMessage.USER_LIST_RESULT, users);
    }

    private NetworkMessage handleAuctionList(NetworkMessage request) {
        return new NetworkMessage(
                NetworkMessage.AUCTION_LIST,
                activeAuctionDtos(auctionManager));
    }

    private NetworkMessage handleAuctionDetail(NetworkMessage message) {
        if (!(message.getPayload() instanceof String auctionId) || auctionId.isBlank()) {
            return error("Payload AUCTION_DETAIL không hợp lệ.");
        }
        Optional<Auction> auctionOpt = auctionManager.getAuction(auctionId);
        if (auctionOpt.isEmpty()) {
            return error("Không tìm thấy phiên đấu giá: " + auctionId);
        }
        Auction auction = auctionOpt.get();
        AuctionDTO auctionDto = new AuctionDTO(
                auction.getAuctionId(),
                auction.getProduct().getName(),
                auction.getCurrentPrice(),
                auction.getStatus(),
                auction.getEndsAt(),
                auction.getWinnerBidderId());
        Product product = auction.getProduct();
        String artist = product instanceof Art art ? art.getArtist() : null;
        String origin = product instanceof Artifact artifact ? artifact.getOrigin() : null;
        Integer year = product instanceof Vehicle vehicle ? vehicle.getManufacturingYear() : null;
        ProductDetailDTO productDetail = new ProductDetailDTO(
                product.getId(),
                product.getSellerId(),
                product.getProductType(),
                product.getName(),
                product.getStartingPrice(),
                artist,
                origin,
                year);
        String sellerUsername = auction.getSeller() != null
                ? auction.getSeller().getUsername()
                : "unknown";
        List<BidDTO> bidHistory = auction.getBidHistory().stream()
                .map(bid -> new BidDTO(
                        bid.getBidId(),
                        auction.getAuctionId(),
                        bid.getBidderId(),
                        bid.getAmount(),
                        bid.getBidTime()))
                .toList();
        AuctionDetailDTO detail = new AuctionDetailDTO(auctionDto, productDetail, sellerUsername, bidHistory);
        return new NetworkMessage(NetworkMessage.AUCTION_DETAIL_RESULT, detail);
    }

    private NetworkMessage handleCancelAuction(NetworkMessage message) {
        if (!(message.getPayload() instanceof String auctionId) || auctionId.isBlank()) {
            return error("Mã phiên không hợp lệ.");
        }
        try {
            auctionManager.cancelAuction(auctionId);
            return new NetworkMessage(
                    NetworkMessage.AUCTION_CANCEL_RESULT,
                    new com.auction.app.common.dto.ProductResultDTO(
                            auctionId, true, "Đã hủy phiên " + auctionId + " thành công."));
        } catch (Exception e) {
            return error("Không thể hủy phiên: " + e.getMessage());
        }
    }

    private NetworkMessage handlePlaceBid(NetworkMessage message) {
        if (!(message.getPayload() instanceof BidRequestDTO request)) {
            return error("Payload PLACE_BID không hợp lệ.");
        }

        try {
            BidDTO result = auctionManager.processBid(request.auctionId(), request);
            return new NetworkMessage(NetworkMessage.BID_RESULT, result);
        } catch (InvalidBidException
                 | AuctionClosedException
                 | IllegalArgumentException
                 | IllegalStateException exception) {
            return error(exception.getMessage());
        }
    }

    private static NetworkMessage error(String message) {
        return new NetworkMessage(
                NetworkMessage.ERROR,
                message == null || message.isBlank()
                        ? "Yêu cầu bị từ chối."
                        : message);
    }

    private void broadcast(NetworkMessage message) {
        for (ClientHandler client : clients) {
            if (!client.send(message)) {
                clients.remove(client);
            }
        }
    }

    /**
     * Dừng server và đóng toàn bộ kết nối client.
     */
    @Override
    public synchronized void close() {
        if (!running && serverSocket == null) {
            auctionManager.removeObserver(networkObserver);
            clientExecutor.shutdownNow();
            return;
        }

        running = false;
        auctionManager.removeObserver(networkObserver);

        ServerSocket socket = serverSocket;
        serverSocket = null;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException exception) {
                LOGGER.log(
                        System.Logger.Level.DEBUG,
                        "Không thể đóng ServerSocket.",
                        exception);
            }
        }

        for (ClientHandler client : clients) {
            client.close();
        }
        clients.clear();
        clientExecutor.shutdownNow();
    }

    /**
     * Tạo danh sách DTO, không gửi trực tiếp model Auction qua mạng.
     *
     * @param manager manager chứa các phiên đấu giá
     * @return danh sách phiên đang hoạt động
     */
    static ArrayList<AuctionDTO> activeAuctionDtos(AuctionManager manager) {
        ArrayList<AuctionDTO> result = new ArrayList<>();

        for (Auction auction : manager.getVisibleAuctions().values()) {
            result.add(new AuctionDTO(
                    auction.getAuctionId(),
                    auction.getProduct().getName(),
                    auction.getCurrentPrice(),
                    auction.getStatus(),
                    auction.getEndsAt(),
                    auction.getWinnerBidderId()));
        }

        return result;
    }
}
