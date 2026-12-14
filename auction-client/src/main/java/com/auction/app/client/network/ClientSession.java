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

    public void connect() throws IOException {
        if (!network.isConnected()) {
            String host = System.getProperty("auction.server.host");
            int port = Integer.parseInt(
                    System.getProperty("auction.server.port", "5050"));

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

            if (host == null || host.isBlank()) {
                host = "localhost";
            }
            network.connect(host, port);
        }
    }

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

    public void requestAuctions(
            Consumer<List<AuctionDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.auctionConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.AUCTION_LIST, "REQUEST"),
                NetworkMessage.AUCTION_LIST,
                errorConsumer);
    }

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

    public void placeBid(
            String auctionId,
            String bidderId,
            double amount,
            Consumer<String> errorConsumer) throws IOException {
        placeBidWithResult(auctionId, bidderId, amount, null, errorConsumer);
    }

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

    private void handleMessage(NetworkMessage message) {
        switch (message.getType()) {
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
            case NetworkMessage.AUCTION_LIST -> {
                // Broadcast "REFRESH" là sự kiện đẩy từ server: chỉ gọi callback làm mới UI,
                // tuyệt đối không hoàn tất hay hủy các request đang chờ trong pendingRequests.
                if (message.getPayload() instanceof String signal && "REFRESH".equals(signal)) {
                    Runnable consumer = auctionRefreshConsumer;
                    if (consumer != null) {
                        consumer.run();
                    }
                } else if (message.getPayload() instanceof List<?> values) {
                    // Phản hồi danh sách phiên đấu giá cho yêu cầu AUCTION_LIST("REQUEST").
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
            case NetworkMessage.ERROR -> failNextPending(String.valueOf(message.getPayload()));
            case NetworkMessage.NEW_BID -> {
                if (message.getPayload() instanceof BidDTO bid
                        && bidConsumer != null) {
                    bidConsumer.accept(bid);
                }
            }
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
            case NetworkMessage.AUCTION_ENDED -> {
                if (message.getPayload() instanceof AuctionEndDTO result
                        && auctionEndConsumer != null) {
                    auctionEndConsumer.accept(result);
                }
            }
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
            // Nhận danh sách tài khoản tóm tắt (UserSummaryDTO) cho màn hình quản trị của Admin.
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
            default -> handleError("Server trả về message không được hỗ trợ.");
        }
    }

    private void handleError(String message) {
        failAllPending(message);
    }

    private void sendRequest(
            NetworkMessage message,
            String expectedResponse,
            Consumer<String> errorConsumer) throws IOException {
        sendRequest(message, Set.of(expectedResponse), errorConsumer);
    }

    private void sendRequest(
            NetworkMessage message,
            Set<String> expectedResponses,
            Consumer<String> errorConsumer) throws IOException {
        PendingRequest pending = new PendingRequest(expectedResponses, errorConsumer);
        addPending(pending);
        try {
            connect();
            network.sendMessage(message);
        } catch (IOException exception) {
            removePending(pending);
            clearCallbacksFor(pending.expectedResponses());
            throw exception;
        }
    }

    private synchronized void addPending(PendingRequest pending) {
        pendingRequests.addLast(pending);
    }

    private synchronized void removePending(PendingRequest pending) {
        pendingRequests.remove(pending);
    }

    private synchronized void completePending(String responseType) {
        Iterator<PendingRequest> iterator = pendingRequests.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expectedResponses().contains(responseType)) {
                iterator.remove();
                return;
            }
        }
    }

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
            clearCallbacksFor(pending.expectedResponses());
            if (pending.errorConsumer() != null) {
                pending.errorConsumer().accept(message);
            }
        } else {
            handleError(message);
        }
    }

    private void failAllPending(String message) {
        List<PendingRequest> pending;
        synchronized (this) {
            pending = List.copyOf(pendingRequests);
            pendingRequests.clear();
        }
        clearAllCallbacks();
        Set<Consumer<String>> notified = new LinkedHashSet<>();
        for (PendingRequest request : pending) {
            if (request.errorConsumer() != null) {
                notified.add(request.errorConsumer());
            }
        }
        notified.forEach(consumer -> consumer.accept(message));
    }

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

    private record PendingRequest(
            Set<String> expectedResponses,
            Consumer<String> errorConsumer) {
    }

    public void requestSellerProducts(
            Consumer<List<ProductDetailDTO>> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.productListConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_LIST, ""),
                NetworkMessage.PRODUCT_LIST_RESULT,
                errorConsumer);
    }

    public void createProduct(
            ProductInputDTO input,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.productResultConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_CREATE, input),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    public void updateProduct(
            ProductUpdateDTO update,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.productResultConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_UPDATE, update),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    public void deleteProduct(
            String productId,
            Consumer<ProductResultDTO> resultConsumer,
            Consumer<String> errorConsumer) throws IOException {
        this.productResultConsumer = resultConsumer;
        sendRequest(
                new NetworkMessage(NetworkMessage.PRODUCT_DELETE, productId),
                NetworkMessage.PRODUCT_RESULT,
                errorConsumer);
    }

    public void createAuction(
            CreateAuctionRequestDTO request,
            Consumer<ProductResultDTO> onSuccess,
            Consumer<String> onError) throws IOException {
        this.createAuctionConsumer = onSuccess;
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
