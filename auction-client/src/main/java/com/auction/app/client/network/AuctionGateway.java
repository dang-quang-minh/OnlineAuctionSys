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

    private static final AuctionGateway INSTANCE = new AuctionGateway(
            ClientSession.getInstance(),
            Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "auction-gateway");
                thread.setDaemon(true);
                return thread;
            }));

    private final ClientSession session;
    private final ExecutorService executor;
    private CompletableFuture<Void> requestTail = CompletableFuture.completedFuture(null);

    private AuctionGateway(ClientSession session, ExecutorService executor) {
        this.session = Objects.requireNonNull(session, "session");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    public static AuctionGateway getInstance() {
        return INSTANCE;
    }

    public CompletionStage<LoginResultDTO> login(String username, String password) {
        return enqueue(result -> session.login(
                username,
                password,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<LoginResultDTO> login(LoginDTO request) {
        Objects.requireNonNull(request, "request");
        return login(request.username(), request.password());
    }

    public CompletionStage<RegisterResultDTO> register(RegisterRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.register(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<List<AuctionDTO>> requestAuctions() {
        return enqueue(result -> session.requestAuctions(
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<AuctionDetailDTO> requestAuctionDetail(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.requestAuctionDetail(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<List<ProductDetailDTO>> requestSellerProducts() {
        return enqueue(result -> session.requestSellerProducts(
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<ProductResultDTO> createProduct(ProductInputDTO product) {
        Objects.requireNonNull(product, "product");
        return enqueue(result -> session.createProduct(
                product,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<ProductResultDTO> updateProduct(ProductUpdateDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.updateProduct(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<ProductResultDTO> deleteProduct(String productId) {
        Objects.requireNonNull(productId, "productId");
        return enqueue(result -> session.deleteProduct(
                productId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<BidDTO> placeBid(BidRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.placeBidWithResult(
                request.auctionId(),
                request.bidderId(),
                request.amount(),
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<BidDTO> placeBid(String auctionId, double amount) {
        return placeBid(new BidRequestDTO(auctionId, getCurrentUserId(), amount));
    }

    public CompletionStage<ProductResultDTO> createAuction(CreateAuctionRequestDTO request) {
        Objects.requireNonNull(request, "request");
        return enqueue(result -> session.createAuction(
                request,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<PaymentResultDTO> payAuction(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.payAuction(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<List<UserSummaryDTO>> requestUsers() {
        return requestUsers("REQUEST");
    }

    public CompletionStage<List<UserSummaryDTO>> requestUsers(String query) {
        return enqueue(result -> session.requestUsers(
                query,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<RegisterResultDTO> lockUser(String username) {
        Objects.requireNonNull(username, "username");
        return enqueue(result -> session.lockUser(
                username,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<RegisterResultDTO> unlockUser(String username) {
        Objects.requireNonNull(username, "username");
        return enqueue(result -> session.unlockUser(
                username,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<ProductResultDTO> cancelAuction(String auctionId) {
        Objects.requireNonNull(auctionId, "auctionId");
        return enqueue(result -> session.cancelAuction(
                auctionId,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public Runnable onNewBid(Consumer<BidDTO> listener) {
        session.setBidConsumer(listener);
        return () -> session.setBidConsumer(null);
    }

    public Runnable onAuctionEnded(Consumer<AuctionEndDTO> listener) {
        session.setAuctionEndConsumer(listener);
        return () -> session.setAuctionEndConsumer(null);
    }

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
        session.disconnect();
    }

    private synchronized <T> CompletionStage<T> enqueue(Request<T> request) {
        CompletableFuture<T> response = new CompletableFuture<>();

        requestTail = requestTail.handle((ignored, previousFailure) -> (Void) null)
                .thenComposeAsync(ignored -> {
                    try {
                        request.send(response);
                    } catch (IOException | RuntimeException exception) {
                        response.completeExceptionally(exception);
                    }
                    return response.handle((value, failure) -> (Void) null);
                }, executor);

        return response.minimalCompletionStage();
    }

    private static void completeWithError(
            CompletableFuture<?> result,
            String message) {
        String errorMessage = message == null || message.isBlank()
                ? "Yêu cầu tới máy chủ thất bại."
                : message;
        result.completeExceptionally(new IOException(errorMessage));
    }

    public CompletionStage<List<UserSummaryDTO>> requestUsers(String keyword) {
        return enqueue(result -> session.requestUsers(
                keyword,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<RegisterResultDTO> lockUser(String targetUserOrUsername) {
        Objects.requireNonNull(targetUserOrUsername, "targetUserOrUsername");
        return enqueue(result -> session.lockUser(
                targetUserOrUsername,
                result::complete,
                message -> completeWithError(result, message)));
    }

    public CompletionStage<RegisterResultDTO> unlockUser(String targetUserOrUsername) {
        Objects.requireNonNull(targetUserOrUsername, "targetUserOrUsername");
        return enqueue(result -> session.unlockUser(
                targetUserOrUsername,
                result::complete,
                message -> completeWithError(result, message)));
    }

    @FunctionalInterface
    private interface Request<T> {
        void send(CompletableFuture<T> response) throws IOException;
    }
}
