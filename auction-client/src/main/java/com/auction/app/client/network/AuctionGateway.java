package com.auction.app.client.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.PaymentResultDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.ProductUpdateDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Asynchronous client-side API for the server operations used by the UI.
 * Network I/O runs away from the JavaFX application thread.
 */
public final class AuctionGateway {

    // Khởi tạo thể hiện duy nhất (Singleton) của AuctionGateway gắn liền với ClientSession
    // và một luồng thực thi đơn (SingleThreadExecutor) chạy ngầm để tuần tự hóa các yêu cầu mạng.
    private static final AuctionGateway INSTANCE = new AuctionGateway(
            ClientSession.getInstance(),
            Executors.newSingleThreadExecutor(task -> {
                // Đặt tên luồng rõ ràng ("auction-gateway") để dễ theo dõi khi gỡ lỗi (debug)
                // và đánh dấu Daemon để tự động kết thúc khi đóng ứng dụng.
                Thread thread = new Thread(task, "auction-gateway");
                thread.setDaemon(true);
                return thread;
            }));

    private final ClientSession session;
    private final ExecutorService executor;
    // Con trỏ nối chuỗi các tác vụ bất đồng bộ (Request Queue Tail),
    // khởi tạo bằng một Future đã hoàn thành sẵn để làm điểm neo đầu tiên.
    private CompletableFuture<Void> requestTail = CompletableFuture.completedFuture(null);

    // Constructor riêng tư (Private) phục vụ mẫu thiết kế Singleton và tiêm phụ thuộc (Dependency Injection),
    // đảm bảo session và executor không bao giờ null.
    private AuctionGateway(ClientSession session, ExecutorService executor) {
        this.session = Objects.requireNonNull(session, "session");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    public static AuctionGateway getInstance() {
        return INSTANCE;
    }

    // Gửi yêu cầu đăng nhập với tên tài khoản và mật khẩu;
    // xếp tác vụ vào hàng đợi bất đồng bộ và trả về CompletionStage chứa kết quả đăng nhập.
    public CompletionStage<LoginResultDTO> login(String username, String password) {
        return enqueue(result -> session.login(
                username,
                password,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Nạp chồng (Overload) phương thức đăng nhập nhận trực tiếp đối tượng LoginDTO,
    // kiểm tra khác null rồi ủy quyền cho hàm login(username, password).
    public CompletionStage<LoginResultDTO> login(LoginDTO request) {
        Objects.requireNonNull(request, "request");
        return login(request.username(), request.password());
    }

    // Gửi yêu cầu đăng ký tài khoản mới lên Server qua hàng đợi bất đồng bộ.
    public CompletionStage<RegisterResultDTO> register(RegisterRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.register(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Lấy danh sách toàn bộ các phiên đấu giá hiện có trên hệ thống.
    public CompletionStage<List<AuctionDTO>> requestAuctions() {
        return enqueue(result -> session.requestAuctions(
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Truy vấn thông tin chi tiết của một phiên đấu giá cụ thể theo mã auctionId.
    public CompletionStage<AuctionDetailDTO> requestAuctionDetail(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.requestAuctionDetail(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Lấy danh sách các sản phẩm thuộc quyền sở hữu của người bán (Seller) đang đăng nhập.
    public CompletionStage<List<ProductDetailDTO>> requestSellerProducts() {
        return enqueue(result -> session.requestSellerProducts(
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Gửi yêu cầu tạo mới một sản phẩm lên Server.
    public CompletionStage<ProductResultDTO> createProduct(ProductInputDTO product) {
        Objects.requireNonNull(product, "product");
        return enqueue(result -> session.createProduct(
                product,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Gửi yêu cầu cập nhật thông tin sản phẩm đã có lên Server.
    public CompletionStage<ProductResultDTO> updateProduct(ProductUpdateDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.updateProduct(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Gửi yêu cầu xóa sản phẩm khỏi hệ thống dựa trên mã productId.
    public CompletionStage<ProductResultDTO> deleteProduct(String productId) {
        Objects.requireNonNull(productId, "productId");
        return enqueue(result -> session.deleteProduct(
                productId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Gửi lệnh đặt giá (Bid) vào phiên đấu giá thông qua đối tượng BidRequestDTO đầy đủ.
    public CompletionStage<BidDTO> placeBid(BidRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.placeBidWithResult(
                request.auctionId(),
                request.bidderId(),
                request.amount(),
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Nạp chồng (Overload) phương thức đặt giá rút gọn:
    // tự động lấy ID của người dùng đang đăng nhập hiện tại (getCurrentUserId) để tạo BidRequestDTO.
    public CompletionStage<BidDTO> placeBid(String auctionId, double amount) {
        return placeBid(new BidRequestDTO(auctionId, getCurrentUserId(), amount));
    }

    // Mở phiên đấu giá mới cho sản phẩm thuộc sở hữu của Seller.
    public CompletionStage<ProductResultDTO> createAuction(CreateAuctionRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.createAuction(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Gửi yêu cầu thanh toán phiên đấu giá mà người dùng hiện tại đã thắng.
    public CompletionStage<PaymentResultDTO> payAuction(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.payAuction(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Tải toàn bộ danh sách tài khoản từ server (dành cho Admin).
    public CompletionStage<List<UserSummaryDTO>> requestUsers() {
        return requestUsers("REQUEST");
    }

    // Tải danh sách tài khoản có lọc theo từ khóa (dành cho Admin).
    public CompletionStage<List<UserSummaryDTO>> requestUsers(String query) {
        return enqueue(result -> session.requestUsers(
                query,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Yêu cầu hủy một phiên đấu giá bất thường (chỉ dành cho Admin).
    public CompletionStage<ProductResultDTO> cancelAuction(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.cancelAuction(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Đăng ký bộ lắng nghe (listener) khi có lượt đặt giá mới (BidDTO) đẩy từ Server xuống
    // và trả về một Runnable để hủy đăng ký (dọn dẹp) khi rời khỏi màn hình.
    public Runnable onNewBid(Consumer<BidDTO> listener) {
        session.setBidConsumer(listener);
        return () -> session.setBidConsumer(null);
    }

    // Đăng ký bộ lắng nghe (listener) khi phiên đấu giá kết thúc (AuctionEndDTO)
    // và trả về một Runnable để gỡ bỏ listener khi đóng phòng đấu giá.
    public Runnable onAuctionEnded(Consumer<AuctionEndDTO> listener) {
        session.setAuctionEndConsumer(listener);
        return () -> session.setAuctionEndConsumer(null);
    }

    // Đăng ký listener nhận tín hiệu làm mới danh sách phiên (AUCTION_LIST "REFRESH") từ server.
    public Runnable onAuctionListRefresh(Runnable listener) {
        session.setAuctionRefreshConsumer(listener);
        return () -> session.setAuctionRefreshConsumer(null);
    }

    public void setNewBidListener(Consumer<BidDTO> listener) {
        session.setBidConsumer(listener);
    }

    public String getCurrentUserId() {
        return session.getCurrentUserId();
    }

    public String getCurrentUserRole() {
        return session.getCurrentUserRole();
    }

    public String getCurrentUsername() {
        return session.getCurrentUsername();
    }

    public void disconnect() {
        synchronized (this) {
            requestTail = requestTail
                    .handle((ignored, err) -> (Void) null)
                    .thenRunAsync(session::disconnect, executor);
        }
    }

    // Xếp hàng tuần tự các yêu cầu mạng (FIFO):
    // đảm bảo mỗi gói tin chỉ được gửi đi sau khi yêu cầu liền trước đã nhận xong phản hồi hoặc báo lỗi,
    // trả về CompletionStage chỉ-đọc.
    private synchronized <T> CompletionStage<T> enqueue(Request<T> request) {
        // Tạo Future đại diện cho kết quả phản hồi của riêng yêu cầu hiện tại.
        CompletableFuture<T> response = new CompletableFuture<>();

        // Nối tiếp tác vụ mới vào đuôi hàng đợi (requestTail):
        // 1. Dùng .handle(...) ở đầu để nuốt lỗi của tác vụ trước (nếu có),
        // tránh việc một gói tin lỗi làm sập/kẹt toàn bộ các gói tin xếp sau nó.
        requestTail = requestTail.handle((ignored, previousFailure) -> (Void) null)
                // 2. Chuyển sang luồng nền (executor) để thực thi gửi gói tin sau khi tác vụ trước đã hoàn tất.
                .thenComposeAsync(ignored -> {
                    try {
                        // Gửi yêu cầu qua Socket và truyền 'response' vào
                        // để callback bên dưới tự đánh dấu hoàn thành khi Server trả lời.
                        request.send(response);
                    } catch (IOException | RuntimeException exception) {
                        response.completeExceptionally(exception);
                    }
                    // 3. Bắt buộc hàng đợi phải chờ cho tới khi 'response' thực sự nhận được phản hồi từ Server
                    // rồi mới mở khóa cho tác vụ tiếp theo.
                    return response.handle((value, failure) -> (Void) null);
                }, executor);

        // Trả về phiên bản CompletionStage tối giản.
        return response.minimalCompletionStage();
    }

    // Hàm tiện ích dùng chung để chuẩn hóa thông báo lỗi từ callback dạng chuỗi (String) thành ngoại lệ IOException
    // và đánh dấu Future thất bại.
    private static void completeWithError(
            CompletableFuture<?> result,
            String message) {
        String errorMessage = message == null || message.isBlank()
                ? "Yêu cầu tới máy chủ thất bại."
                : message;
        result.completeExceptionally(new IOException(errorMessage));
    }

    // Chức năng quản trị (Admin):
    // gửi yêu cầu khóa tài khoản người dùng (theo ID hoặc tên đăng nhập) qua hàng đợi bất đồng bộ.
    public CompletionStage<RegisterResultDTO> lockUser(String targetUserOrUsername) {
        Objects.requireNonNull(targetUserOrUsername, "targetUserOrUsername");
        return enqueue(result -> session.lockUser(
                targetUserOrUsername,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Chức năng quản trị (Admin): gửi yêu cầu mở khóa tài khoản người dùng đang bị đình chỉ.
    public CompletionStage<RegisterResultDTO> unlockUser(String targetUserOrUsername) {
        Objects.requireNonNull(targetUserOrUsername, "targetUserOrUsername");
        return enqueue(result -> session.unlockUser(
                targetUserOrUsername,
                result::complete,
                message -> completeWithError(result, message)));
    }

    // Giao diện hàm nội bộ đại diện cho một thao tác gửi gói tin có thể ném ra ngoại lệ mạng IOException.
    @FunctionalInterface
    private interface Request<T> {
        void send(CompletableFuture<T> response) throws IOException;
    }
}
