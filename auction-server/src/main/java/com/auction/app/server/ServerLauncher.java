package com.auction.app.server;

import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import com.auction.app.common.observer.Observer;
import com.auction.app.server.network.AccountHandler;
import com.auction.app.server.network.ProductCatalogHandler;
import com.auction.app.server.network.ServerNetwork;
import com.auction.app.server.repository.AuctionDataSnapshot;
import com.auction.app.server.repository.SqlStorageRepository;
import com.auction.app.server.repository.StorageRepository;
import com.auction.app.server.service.AccountService;
import com.auction.app.server.service.AuctionManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Điểm vào khởi chạy và điều phối toàn bộ vòng đời server đấu giá Socket.
 * Kết nối thống nhất 3 miền dữ liệu (tài khoản, sản phẩm, phiên đấu giá) vào cùng một file snapshot
 * để đảm bảo lưu đồng bộ và khôi phục trọn vẹn sau khi tắt/mở lại server.
 */
public final class ServerLauncher {

    public static final String DEFAULT_SNAPSHOT_PATH = "data/auction.db";
    private static final System.Logger LOGGER = System.getLogger(ServerLauncher.class.getName());

    // Giữ tham chiếu tới phiên bản server đang chạy qua hàm main() để hỗ trợ lời gọi tĩnh saveCurrentSnapshot()
    private static volatile ServerInstance activeInstance;

    private ServerLauncher() {
    }

    /**
     * Khởi chạy server độc lập từ dòng lệnh (mặc định lắng nghe cổng 5050 và lưu vào DEFAULT_SNAPSHOT_PATH).
     */
    public static void main(String[] args) throws InterruptedException, IOException {
        // Đọc cấu hình cổng lắng nghe và đường dẫn file snapshot từ tham số dòng lệnh hoặc System property
        int port = args.length == 0 ? 5050 : Integer.parseInt(args[0]);
        String snapshotPath = args.length >= 2
                ? args[1]
                : System.getProperty("auction.snapshot.path", DEFAULT_SNAPSHOT_PATH);

        // Khởi tạo toàn bộ server với dữ liệu khôi phục từ file (hoặc tạo dữ liệu demo nếu chạy lần đầu)
        ServerInstance instance = start(port, Path.of(snapshotPath), true);
        activeInstance = instance;

        // Đăng ký Shutdown Hook để khi dừng tiến trình (Ctrl+C / tắt JVM) luôn lưu snapshot lần cuối trước khi đóng
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            instance.close();
            if (activeInstance == instance) {
                activeInstance = null;
            }
        }, "auction-server-shutdown"));

        System.out.println("Auction server listening on port " + instance.getPort());
        // Giữ luồng main chờ vô hạn cho tới khi tiến trình server bị dừng
        new CountDownLatch(1).await();
    }

    /**
     * Điểm vào lập trình (mặc định không tạo dữ liệu demo) cho kiểm thử tích hợp và kịch bản khởi động lại server.
     *
     * @param port         cổng lắng nghe (truyền 0 để hệ điều hành tự cấp cổng trống)
     * @param snapshotPath đường dẫn file snapshot dùng để lưu và khôi phục dữ liệu
     * @return đối tượng {@link ServerInstance} đang chạy (hỗ trợ try-with-resources để tắt gọn)
     * @throws IOException nếu không mở được ServerSocket trên cổng yêu cầu
     */
    public static ServerInstance start(int port, Path snapshotPath) throws IOException {
        return start(port, snapshotPath, false);
    }

    /**
     * Khởi chạy đầy đủ một phiên bản server độc lập có nối đủ AccountService, ProductCatalogHandler,
     * AuctionManager và cơ chế lưu/khôi phục snapshot đồng nhất.
     *
     * @param port         cổng lắng nghe (0 để lấy cổng trống ngẫu nhiên)
     * @param snapshotPath đường dẫn file snapshot (nếu null sẽ dùng {@link #DEFAULT_SNAPSHOT_PATH})
     * @param seedDemo     true nếu muốn tạo dữ liệu mẫu khi chưa có file snapshot hợp lệ
     * @return đối tượng {@link ServerInstance} quản lý vòng đời server vừa khởi chạy
     * @throws IOException nếu khởi động tầng mạng thất bại
     */
    public static ServerInstance start(int port, Path snapshotPath, boolean seedDemo) throws IOException {
        // Chuẩn hóa đường dẫn snapshot đích và khởi tạo các thành phần độc lập cho phiên bản server này
        Path resolvedPath = (snapshotPath != null ? snapshotPath : Path.of(DEFAULT_SNAPSHOT_PATH))
                .toAbsolutePath()
                .normalize();
        String snapshotPathStr = resolvedPath.toString();

        StorageRepository storageRepository = new SqlStorageRepository();
        AuctionManager auctionManager = AuctionManager.createNew();
        ConcurrentMap<String, Product> productStore = new ConcurrentHashMap<>();
        Object snapshotLock = new Object();

        AuctionDataSnapshot restoredSnapshot = loadSnapshotSafely(storageRepository, snapshotPathStr);
        AccountService accountService = new AccountService(
                storageRepository, snapshotPathStr, snapshotLock, restoredSnapshot);

        Consumer<Auction> persistSnapshot = pendingAuction -> persistUnifiedSnapshot(
                snapshotLock, storageRepository, snapshotPathStr, accountService, productStore,
                auctionManager, pendingAuction);
        Runnable saveSnapshotAction = () -> persistSnapshot.accept(null);

        // Định nghĩa observer lắng nghe các sự kiện làm thay đổi trạng thái phiên để tự động ghi snapshot
        Observer persistenceObserver = message -> {
            if (shouldPersistOnEvent(message)) {
                saveSnapshotAction.run();
            }
        };

        // Thực hiện toàn bộ quá trình đăng ký observer + khôi phục dữ liệu trong cùng snapshotLock
        // để nếu có phiên đã quá hạn tự đóng ngay khi nạp, lệnh lưu sẽ đợi nạp xong hết các phiên khác
        synchronized (snapshotLock) {
            auctionManager.registerObserver(persistenceObserver);
            restoreSnapshotOrSeed(
                    restoredSnapshot,
                    accountService,
                    productStore,
                    auctionManager,
                    seedDemo,
                    saveSnapshotAction);
        }

        // Gắn callback lưu tổng hợp vào AccountService để mọi lần đăng ký/khóa/mở khóa không ghi đè mất phiên
        accountService.setOnStateChanged(saveSnapshotAction);

        // Kiểm tra sản phẩm có đang thuộc phiên OPEN/RUNNING hay không để chặn sửa/xóa (tích hợp Job 4)
        Predicate<String> inAuctionChecker = productId -> auctionManager.getActiveAuctions().values().stream()
                .anyMatch(auction -> auction.getProduct() != null
                        && productId.equals(auction.getProduct().getId()));

        // Nối AccountHandler và ProductCatalogHandler (dùng chung productStore + callback lưu + inAuctionChecker)
        AccountHandler accountHandler = new AccountHandler(accountService);
        ProductCatalogHandler productCatalogHandler = new ProductCatalogHandler(
                productStore,
                saveSnapshotAction,
                auctionManager::isProductUnavailableForAuction,
                auctionManager::getProductListingStatus,
                snapshotLock);

        Consumer<Auction> auctionCreator = auction -> {
            synchronized (snapshotLock) {
                Product product = auction.getProduct();
                if (productStore.get(product.getId()) != product) {
                    throw new IllegalArgumentException("Sản phẩm đã thay đổi hoặc không còn trong danh mục.");
                }
                auctionManager.createAuction(auction, persistSnapshot);
            }
        };

        // Khởi tạo cổng mạng Socket với đủ 5 thành phần đã ghép thống nhất.
        ServerNetwork serverNetwork = new ServerNetwork(
                port,
                auctionManager,
                accountHandler,

                productCatalogHandler,
                accountService,
                auctionCreator);

        // Bắt đầu lắng nghe kết nối; nếu bind cổng thất bại thì đóng AuctionManager ngay để không rò rỉ luồng
        try {
            serverNetwork.start();
        } catch (IOException | RuntimeException exception) {
            auctionManager.removeObserver(persistenceObserver);
            auctionManager.close();
            throw exception;
        }

        return new ServerInstance(
                resolvedPath,
                accountService,
                productStore,
                auctionManager,
                serverNetwork,
                persistenceObserver,
                saveSnapshotAction);
    }

    /**
     * Lưu trạng thái dữ liệu toàn hệ thống xuống file snapshot bền vững cho server đang chạy qua main().
     */
    public static synchronized void saveCurrentSnapshot() {
        ServerInstance current = activeInstance;
        if (current != null) {
            current.saveSnapshot();
        }
    }

    // Xác định những sự kiện từ AuctionManager làm thay đổi dữ liệu phiên cần được ghi ngay xuống snapshot
    private static boolean shouldPersistOnEvent(NetworkMessage message) {
        if (message == null || message.getType() == null) {
            return false;
        }
        return switch (message.getType()) {
            case NetworkMessage.NEW_BID,
                 NetworkMessage.AUCTION_ENDED,
                 NetworkMessage.PAYMENT_RESULT -> true;
            case NetworkMessage.AUCTION_LIST -> "REFRESH".equals(message.getPayload());
            default -> false;
        };
    }

    // Ghi đồng bộ một bản snapshot đầy đủ gồm cả 3 miền dữ liệu (users, products, auctions) xuống SQLite
    private static void persistUnifiedSnapshot(
            Object snapshotLock,
            StorageRepository storageRepository,
            String snapshotPath,
            AccountService accountService,
            Map<String, Product> productStore,
            AuctionManager auctionManager,
            Auction pendingAuction) {
        synchronized (snapshotLock) {
            try {
                Map<String, Auction> auctions = auctionManager.getAllAuctions();
                if (pendingAuction != null) {
                    auctions.put(pendingAuction.getAuctionId(), pendingAuction);
                }
                for (Auction auction : auctions.values()) {
                    if (auction != null && auction.getProduct() != null) {
                        productStore.putIfAbsent(auction.getProduct().getId(), auction.getProduct());
                    }
                }
                // Tạo bản chụp an toàn từ trạng thái hiện tại của cả 3 thành phần rồi ghi nguyên tử xuống đĩa.
                AuctionDataSnapshot snapshot = new AuctionDataSnapshot(
                        accountService.getAllUsers(),
                        productStore,
                        auctions);
                storageRepository.save(snapshotPath, snapshot);
                LOGGER.log(System.Logger.Level.DEBUG, "Đã lưu snapshot tổng hợp tại: " + snapshotPath);
            } catch (IOException exception) {
                throw new UncheckedIOException("Không thể lưu dữ liệu hệ thống.", exception);
            }
        }
    }

    // Khôi phục sản phẩm, phiên đấu giá và đồng bộ danh tính người dùng từ file snapshot;
    // nếu chưa có file snapshot hợp lệ và seedDemo=true thì tạo dữ liệu demo ban đầu
    private static void restoreSnapshotOrSeed(
            AuctionDataSnapshot snapshot,
            AccountService accountService,
            ConcurrentMap<String, Product> productStore,
            AuctionManager auctionManager,
            boolean seedDemo, Runnable saveSnapshotAction) {
        Map<String, User> users = accountService.getAllUsers();
        users.values().forEach(auctionManager::registerUser);

        if (snapshot == null) {
            if (seedDemo) {
                seedDemoAuction(accountService, productStore, auctionManager);
                saveSnapshotAction.run(); // Ghi ngay dữ liệu mẫu xuống data/auction.db
            }
            return;
        }

        restoreProductCatalog(snapshot, users, productStore);

        int restoredAuctions = 0;
        for (Auction auction : snapshot.getAuctions().values()) {
            if (auction == null) {
                continue;
            }
            try {
                auctionManager.createAuction(auction);
                restoredAuctions++;
            } catch (RuntimeException exception) {
                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "Bỏ qua phiên đấu giá không thể khôi phục (" + auction.getAuctionId() + "): "
                                + exception.getMessage(),
                        exception);
            }
        }

        LOGGER.log(
                System.Logger.Level.INFO,
                "Đã khôi phục snapshot (users=" + users.size() + ", products=" + productStore.size()
                        + ", auctions=" + restoredAuctions + ").");
    }

    private static void restoreProductCatalog(
            AuctionDataSnapshot snapshot, Map<String, User> users, Map<String, Product> productStore) {
        snapshot.getProducts().forEach((productId, product) -> {
            if (productId != null && product != null) {
                productStore.put(productId, product);
            }
        });

        if (!snapshot.hasCompleteProductCatalog()) {
            for (User user : users.values()) {
                if (user instanceof Seller seller) {
                    for (Product product : seller.getProducts()) {
                        restoreMissingProduct(productStore, product);
                    }
                }
            }
            for (Auction auction : snapshot.getAuctions().values()) {
                if (auction != null) {
                    restoreMissingProduct(productStore, auction.getProduct());
                }
            }
        }

        for (User user : users.values()) {
            if (user instanceof Seller seller) {
                for (Product product : seller.getProducts()) {
                    if (product != null && product.getId() != null && productStore.get(product.getId()) != product) {
                        seller.removeProduct(product.getId());
                    }
                }
            }
        }
        for (Product product : productStore.values()) {
            if (users.get(product.getSellerId()) instanceof Seller seller && !seller.ownsProduct(product.getId())) {
                seller.addProduct(product);
            }
        }
    }

    private static void restoreMissingProduct(Map<String, Product> productStore, Product product) {
        if (product != null && product.getId() != null) {
            productStore.putIfAbsent(product.getId(), product);
        }
    }

    // Đọc file snapshot với cơ chế phòng thủ trước mọi lỗi file rỗng, file hỏng hoặc sai kiểu dữ liệu
    private static AuctionDataSnapshot loadSnapshotSafely(
            StorageRepository storageRepository,
            String snapshotPath) {
        try {
            Object loaded = storageRepository.load(snapshotPath);
            if (loaded == null) {
                return null;
            }
            if (loaded instanceof AuctionDataSnapshot snapshot) {
                return snapshot;
            }
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "Nội dung snapshot không đúng kiểu AuctionDataSnapshot tại: " + snapshotPath);
            return null;
        } catch (IOException | ClassNotFoundException | ClassCastException exception) {
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "Không thể nạp snapshot (file trống hoặc bị hỏng), khởi tạo trạng thái mới.",
                    exception);
            return null;
        }
    }

    // Tạo một phiên đấu giá mẫu khi khởi chạy demo lần đầu (chỉ chạy khi seedDemo=true và chưa có snapshot)
    private static void seedDemoAuction(
            AccountService accountService,
            ConcurrentMap<String, Product> productStore,
            AuctionManager manager) {
        accountService.register(new RegisterRequestDTO("seller", "seller@example.com", "demo", "SELLER"));
        Seller seller = new Seller("seller-demo", "seller", "demo", "seller@example.com");
        Art demoProduct = new Art(
                "product-demo", seller.getId(), "Tranh phong cảnh", 1_000_000, "Nghệ sĩ demo");
        seller.addProduct(demoProduct);
        productStore.put(demoProduct.getId(), demoProduct);
        manager.registerUser(seller);

        Auction auction = new Auction(
                "auction-demo",
                demoProduct,
                seller,
                Instant.now().plusSeconds(3600));
        auction.start();
        manager.createAuction(auction);
    }

    /**
     * Đại diện cho một phiên bản server đang chạy, cho phép kiểm thử hoặc công cụ quản lý
     * lấy cổng lắng nghe, ép lưu snapshot thủ công và đóng server an toàn (AutoCloseable).
     */
    public static final class ServerInstance implements AutoCloseable {

        private final Path snapshotPath;
        private final AccountService accountService;
        private final ConcurrentMap<String, Product> productStore;
        private final AuctionManager auctionManager;
        private final ServerNetwork serverNetwork;
        private final Observer persistenceObserver;
        private final Runnable saveSnapshotAction;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private ServerInstance(
                Path snapshotPath,
                AccountService accountService,
                ConcurrentMap<String, Product> productStore,
                AuctionManager auctionManager,
                ServerNetwork serverNetwork,
                Observer persistenceObserver,
                Runnable saveSnapshotAction) {
            this.snapshotPath = Objects.requireNonNull(snapshotPath, "snapshotPath");
            this.accountService = Objects.requireNonNull(accountService, "accountService");
            this.productStore = Objects.requireNonNull(productStore, "productStore");
            this.auctionManager = Objects.requireNonNull(auctionManager, "auctionManager");
            this.serverNetwork = Objects.requireNonNull(serverNetwork, "serverNetwork");
            this.persistenceObserver = Objects.requireNonNull(persistenceObserver, "persistenceObserver");
            this.saveSnapshotAction = Objects.requireNonNull(saveSnapshotAction, "saveSnapshotAction");
        }

        public int getPort() {
            return serverNetwork.getPort();
        }

        public Path getSnapshotPath() {
            return snapshotPath;
        }

        public AccountService getAccountService() {
            return accountService;
        }

        public AuctionManager getAuctionManager() {
            return auctionManager;
        }

        public Map<String, Product> getProductStore() {
            return Collections.unmodifiableMap(productStore);
        }

        public ServerNetwork getServerNetwork() {
            return serverNetwork;
        }

        /**
         * Chủ động lưu ngay toàn bộ trạng thái hiện tại (tài khoản, sản phẩm, phiên đấu giá) xuống đĩa.
         */
        public void saveSnapshot() {
            saveSnapshotAction.run();
        }

        /**
         * Dừng server theo đúng trình tự an toàn:
         * 1. Ngừng nhận kết nối và đóng các socket client.
         * 2. Dừng bộ đếm lịch đóng phiên của AuctionManager để dữ liệu đứng yên.
         * 3. Ghi bản snapshot cuối cùng xuống đĩa để không thất thoát bất kỳ thay đổi nào.
         */
        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            auctionManager.removeObserver(persistenceObserver);
            serverNetwork.close();
            auctionManager.close();
            try {
                saveSnapshot();
            } catch (UncheckedIOException exception) {
                LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu snapshot khi dừng server.", exception);
            }
        }
    }
}
