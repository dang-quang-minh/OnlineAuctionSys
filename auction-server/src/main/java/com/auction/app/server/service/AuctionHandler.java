package com.auction.app.server.service;

import com.auction.app.common.dto.AuctionCreateDTO;
import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Artifact;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.product.Vehicle;
import com.auction.app.common.model.user.Seller;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Dịch vụ tạo, xem chi tiết và theo dõi phiên đấu giá. */
public final class AuctionHandler {
    private final AuctionManager manager;

    public AuctionHandler(AuctionManager manager) {
        this.manager = Objects.requireNonNull(manager, "manager");
    }

    public AuctionDTO createAuction(AuctionCreateDTO request, Seller seller, Product product) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(product, "product");
        if (!Double.isFinite(request.startingPrice()) || request.startingPrice() < 0
                || Double.compare(request.startingPrice(), product.getStartingPrice()) != 0) {
            throw new IllegalArgumentException("Giá khởi điểm phải khớp với giá của sản phẩm.");
        }
        return openAuction(request.productId(), seller, product, Duration.ofSeconds(request.durationSeconds()));
    }

    /** Xử lý CREATE_AUCTION với thời lượng theo phút từ client. */
    public AuctionDTO createAuction(CreateAuctionRequestDTO request, Seller seller, Product product) {
        Objects.requireNonNull(request, "request");
        Duration duration;
        try {
            duration = Duration.ofMinutes(request.durationMinutes());
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Thời gian đấu giá không hợp lệ.", exception);
        }
        return openAuction(request.productId(), seller, product, duration);
    }

    private AuctionDTO openAuction(String productId, Seller seller, Product product, Duration duration) {
        Objects.requireNonNull(seller, "seller");
        Objects.requireNonNull(product, "product");
        if (!product.getId().equals(productId)) {
            throw new IllegalArgumentException("Sản phẩm không khớp với yêu cầu.");
        }
        if (!seller.getId().equals(product.getSellerId())) {
            throw new IllegalArgumentException("Sản phẩm không thuộc quyền sở hữu của bạn.");
        }
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Thời gian đấu giá phải lớn hơn 0.");
        }

        Instant endsAt;
        try {
            endsAt = Instant.now().plus(duration);
        } catch (DateTimeException | ArithmeticException exception) {
            throw new IllegalArgumentException("Thời gian đấu giá không hợp lệ.", exception);
        }
        String auctionId = "AUC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        Auction auction = new Auction(auctionId, product, seller, endsAt);
        auction.start();
        manager.createAuction(auction);
        manager.notifyObservers(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
        return summary(auction, auction.snapshot());
    }

    public Auction getAuction(String auctionId) {
        return manager.getAuction(auctionId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy phiên đấu giá: " + auctionId));
    }

    /**
     * Dữ liệu chi tiết gồm hạn chót mới nhất và lịch sử bid theo thứ tự server nhận.
     * Biểu đồ dùng amount và bidTime, còn bidId dùng để khử trùng với NEW_BID.
     */
    public AuctionDetailDTO getAuctionDetail(String auctionId) {
        Auction auction = getAuction(auctionId);
        Auction.State state = auction.snapshot();
        Product product = auction.getProduct();
        ProductDetailDTO productDetail = new ProductDetailDTO(
                product.getId(), product.getSellerId(), product.getProductType(),
                product.getName(), product.getStartingPrice(),
                product instanceof Art art ? art.getArtist() : null,
                product instanceof Artifact artifact ? artifact.getOrigin() : null,
                product instanceof Vehicle vehicle ? vehicle.getManufacturingYear() : null);
        List<BidDTO> bids = state.bids().stream()
                .map(bid -> new BidDTO(bid.getBidId(), auctionId,
                        bid.getBidderId(), bid.getAmount(), bid.getBidTime()))
                .toList();
        return new AuctionDetailDTO(summary(auction, state), productDetail, auction.getSeller().getUsername(), bids);
    }

    /** userId lấy từ phiên đăng nhập đã xác thực của bên gọi. */
    public void setAuctionFollowed(String userId, String auctionId, boolean following) {
        requireUserId(userId);
        getAuction(auctionId).setFollowedBy(userId, following);
    }

    public List<AuctionDTO> getFollowedAuctions(String userId) {
        requireUserId(userId);
        return manager.getAllAuctions().values().stream()
                .filter(auction -> auction.isFollowedBy(userId))
                .map(auction -> summary(auction, auction.snapshot()))
                .sorted(Comparator.comparing(AuctionDTO::endsAt).thenComparing(AuctionDTO::auctionId))
                .toList();
    }

    private static AuctionDTO summary(Auction auction, Auction.State state) {
        return new AuctionDTO(auction.getAuctionId(), auction.getProduct().getName(), state.currentPrice(),
                state.status(), state.endsAt(), state.winnerBidderId());
    }

    private static void requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId không được để trống.");
        }
    }
}
