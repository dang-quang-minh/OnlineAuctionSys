package com.auction.app.common.model;

import com.auction.app.common.exception.AuctionClosedException;
import com.auction.app.common.exception.InvalidBidException;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Seller;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Một phiên đấu giá cho một sản phẩm.
 */
public class Auction implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final long ANTI_SNIPING_SECONDS = 30;

    // ID của phiên (immutable)
    private final String auctionId;

    // Sản phẩm cần đấu giá (immutable)
    private final Product product;

    // Người bán (immutable)
    private final Seller seller;

    // Thời điểm đóng phiên, có thể thay đổi khi nhận bid sát giờ.
    private Instant endsAt;

    // Khóa riêng của mỗi phiên bảo vệ giá, lịch sử, hạn chót và trạng thái khi có nhiều client.
    private transient ReentrantLock lock = new ReentrantLock();

    // Lịch sử nội bộ được ghi dưới khóa. Bên đọc nhận bản sao qua getBidHistory hoặc snapshot.
    private final List<Bid> bids = new ArrayList<>();
    // Một mã người dùng xuất hiện tối đa một lần, kể cả khi thao tác theo dõi được gửi lại.
    private Set<String> followerIds = new HashSet<>();


    // Giá đặt cao nhất của phiên (mutable, real-time)
    private double currentPrice;
    private AuctionStatus status = AuctionStatus.OPEN;

    private void readObject(ObjectInputStream in)
            throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        // Snapshot tuần tự hóa của Java bỏ qua khóa transient. Tạo khóa mới sau khi đọc.
        this.lock = new ReentrantLock();
        // Snapshot từ trước Week 15 có thể chưa chứa tập người theo dõi.
        if (followerIds == null) {
            followerIds = new HashSet<>();
        }
    }

    // Sao chép toàn bộ trạng thái khả biến (endsAt, bids, followerIds, currentPrice, status) dưới khóa
    // để bản ghi tuần tự hóa Java nhất quán kể cả khi có luồng đặt giá/theo dõi đồng thời.
    @Serial
    private void writeObject(ObjectOutputStream out) throws IOException {
        ObjectOutputStream.PutField fields = out.putFields();
        fields.put("auctionId", auctionId);
        fields.put("product", product);
        fields.put("seller", seller);
        lock.lock();
        try {
            fields.put("endsAt", endsAt);
            fields.put("bids", new ArrayList<>(bids));
            fields.put("followerIds", new HashSet<>(followerIds));
            fields.put("currentPrice", currentPrice);
            fields.put("status", status);
        } finally {
            lock.unlock();
        }
        out.writeFields();
    }

    // Constructor nhập thông tin chung cho phiên đấu giá
    // và thời điểm kết thúc phiên, đồng thời kiểm tra ngoại lệ phát sinh
    public Auction(String auctionId,
                   Product product,
                   Seller seller,
                   Instant endsAt) {

        // Nếu đầu vào là null thì ném NullPointerException cùng message tương ứng
        this.auctionId = Objects.requireNonNull(auctionId, "auctionId");
        this.product = Objects.requireNonNull(product, "product");
        this.seller = Objects.requireNonNull(seller, "seller");
        this.endsAt = Objects.requireNonNull(endsAt, "endsAt");

        // Nếu thời gian không hợp lệ thì ném ra ngoại lệ tương ứng
        if (!this.endsAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException(
                    "Thời gian kết thúc phải ở tương lai."
            );
        }

        // Ném ra ngoại lệ với trường hợp tương ứng
        if (!Double.isFinite(product.getStartingPrice()) || product.getStartingPrice() < 0) {
            throw new IllegalArgumentException("Giá khởi điểm phải là số hữu hạn và không âm.");
        }

        this.currentPrice = product.getStartingPrice();
    }

    // Các phương thức lấy các thuộc tính immutable
    // nên không cần cài lock.lock()

    public String getAuctionId() {
        return auctionId;
    }

    public Product getProduct() {
        return product;
    }

    public Seller getSeller() {
        return seller;
    }

    // Phương thức lấy ra mức giá hiện tại
    public double getCurrentPrice() {
        lock.lock();
        try {
            return currentPrice;
        } finally {
            lock.unlock();
        }
    }

    // Phương thức lấy ra trạng thái hiện tai của phiên đấu giá
    public AuctionStatus getStatus() {
        lock.lock();
        try {
            return status;
        } finally {
            lock.unlock();
        }
    }

    public Instant getEndsAt() {
        lock.lock();
        try {
            return endsAt;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Đọc giá, hạn chót, trạng thái và lịch sử trong cùng vùng khóa.
     * Giá trong bản chụp khớp với lịch sử kể cả khi có bid đến đồng thời.
     * {@code List.copyOf} bảo vệ danh sách nội bộ khi service chuyển dữ liệu sang DTO.
     */
    public State snapshot() {
        lock.lock();
        try {
            return new State(currentPrice, status, endsAt, getWinnerBidderId(), List.copyOf(bids));
        } finally {
            lock.unlock();
        }
    }

    public record State(double currentPrice, AuctionStatus status, Instant endsAt,
                        String winnerBidderId, List<Bid> bids) {
    }

    public void setFollowedBy(String userId, boolean following) {
        Objects.requireNonNull(userId, "userId");
        lock.lock();
        try {
            if (following) {
                followerIds.add(userId);
            } else {
                followerIds.remove(userId);
            }
        } finally {
            lock.unlock();
        }
    }

    public boolean isFollowedBy(String userId) {
        lock.lock();
        try {
            return followerIds.contains(userId);
        } finally {
            lock.unlock();
        }
    }

    // Phương thức lấy ra lịch sử đặt giá ở hiện tại
    public List<Bid> getBidHistory() {
        lock.lock();
        try {
            return List.copyOf(bids);
        } finally {
            lock.unlock();
        }
    }

    // Phương thức mở phiên đấu giá
    public void start() {
        lock.lock();
        try {
            if (status != AuctionStatus.OPEN) {
                throw new IllegalStateException("Chỉ phiên OPEN mới có thể bắt đầu.");
            }
            status = AuctionStatus.RUNNING;
        } finally {
            lock.unlock();
        }
    }

    // Phương thức đóng phiên đấu giá:
    // - Nếu không có lượt đặt giá nào -> tự động chuyển thành CANCELED.
    // - Nếu có ít nhất 1 lượt đặt giá -> chuyển thành FINISHED để chờ người thắng thanh toán.
    public void finish() {
        lock.lock();
        try {
            if (status != AuctionStatus.RUNNING) {
                throw new IllegalStateException("Chỉ phiên RUNNING mới có thể kết thúc.");
            }
            status = bids.isEmpty() ? AuctionStatus.CANCELED : AuctionStatus.FINISHED;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Kiểm tra hạn hiện tại và đóng phiên trong cùng vùng khóa mà {@code placeBid} sử dụng.
     * {@link ReentrantLock} cho phép luồng đã giữ khóa gọi lại {@link #finish()} dưới chính khóa đó.
     */
    public boolean finishIfDue(Instant now) {
        lock.lock();
        try {
            if (status != AuctionStatus.RUNNING || now.isBefore(endsAt)) {
                return false;
            }
            finish();
            return true;
        } finally {
            lock.unlock();
        }
    }

    // Phương thức giúp thanh toán cho phiên
    // (cần xem lại luồng chương trình)
    public void markPaid() {
        lock.lock();
        try {
            if (status != AuctionStatus.FINISHED) {
                throw new IllegalStateException(
                        "Chỉ phiên FINISHED mới có thể thanh toán."
                );
            }

            if (getBidHistory().isEmpty()) {
                throw new IllegalStateException("Phiên đấu giá không có người thắng, không thể chuyển sang PAID.");
            }
            status = AuctionStatus.PAID;
        } finally {
            lock.unlock();
        }
    }

    // Phương thức giúp hủy phiên đấu giá
    public void cancel() {
        lock.lock();
        try {
            if (status != AuctionStatus.FINISHED) {
                throw new IllegalStateException("Chỉ phiên FINISHED mới có thể bị hủy.");
            }
            status = AuctionStatus.CANCELED;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Quản trị viên hủy phiên bất thường.
     */
    public void cancelByAdmin() {
        lock.lock();
        try {
            if (status == AuctionStatus.PAID) {
                throw new IllegalStateException("Phiên đã thanh toán thành công không thể bị hủy.");
            }
            status = AuctionStatus.CANCELED;
        } finally {
            lock.unlock();
        }
    }

    public Bid placeBid(double amount, String bidderId)
            throws AuctionClosedException, InvalidBidException {
        return placeBid(amount, bidderId, Clock.systemUTC());
    }

    /**
     * Dùng cùng {@link Clock} với bộ lịch của server. Test có thể truyền đồng hồ kiểm soát được.
     * Bid hợp lệ trong 30 giây cuối cộng 30 giây vào hạn chót để các bidder có thời gian phản hồi.
     */
    public Bid placeBid(double amount, String bidderId, Clock clock)
            throws AuctionClosedException, InvalidBidException {
        // Kiểm tra sự tồn tại của ID của người đặt giá
        // và ném NullPointerException (bidderId không được null) hoặc IllegalArgumentException tùy điều kiện
        Objects.requireNonNull(bidderId, "bidderId");
        if (bidderId.isBlank()) {
            throw new IllegalArgumentException("bidderId không được để trống.");
        }
        // Xét giá và ghi bid trong cùng vùng khóa để hai luồng luôn so với giá mới nhất.
        lock.lock();
        try {

            // Phiên cần ở trạng thái RUNNING và thời điểm nhận bid phải trước hạn.
            if (status != AuctionStatus.RUNNING) {
                throw new AuctionClosedException(
                        auctionId,
                        status.name()
                );
            }
            // Lấy giờ khi đến lượt luồng giữ khóa. Dùng cùng mốc này trong lịch sử bid.
            Instant bidTime = clock.instant();
            if (!bidTime.isBefore(endsAt)) {
                throw new AuctionClosedException(auctionId, "EXPIRED");
            }

            // ném ra InvalidBidException nếu mức giá không hợp lệ hoặc không đánh bại được
            // mức giá cũ
            if (!Double.isFinite(amount) || amount <= 0) {
                throw new InvalidBidException("Giá đặt phải là số hữu hạn và lớn hơn 0.");
            }
            if (amount <= currentPrice) {
                throw new InvalidBidException(currentPrice, amount);
            }
            // Mọi điều kiện đã đạt. Gia hạn, ghi lịch sử và cập nhật giá dưới cùng khóa.
            Bid bid = new Bid(
                    UUID.randomUUID().toString(),
                    bidderId,
                    amount,
                    bidTime
            );
            if (!bidTime.isBefore(endsAt.minusSeconds(ANTI_SNIPING_SECONDS))) {
                Instant latestExtendableDeadline = Instant.MAX.minusSeconds(ANTI_SNIPING_SECONDS);
                endsAt = endsAt.isAfter(latestExtendableDeadline)
                        ? Instant.MAX
                        : endsAt.plusSeconds(ANTI_SNIPING_SECONDS);
            }
            bids.add(bid);
            currentPrice = amount;

            return bid;
        } finally {
            lock.unlock();
        }
    }

    // Phương thức lấy ra lần đặt giá thắng cuộc bằng cách lấy max của bids
    public Optional<Bid> getWinningBid() {
        lock.lock();
        try {
            return bids.stream()
                    .max(Comparator.comparingDouble(Bid::getAmount));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Lấy mã định danh của người dùng đang giữ mức giá cao nhất hiện tại
     * hoặc người thắng cuộc của phiên đấu giá.
     *
     * @return mã định danh người đặt giá thắng cuộc, hoặc {@code null} nếu phiên chưa có lượt đặt giá nào
     */
    public String getWinnerBidderId() {
        return getWinningBid()
                .map(Bid::getBidderId)
                .orElse(null);
    }

    /**
     * Khôi phục toàn bộ trạng thái của phiên đấu giá từ dữ liệu lưu trữ bền vững (SQLite).
     * Phương thức ghi đè trực tiếp thời gian kết thúc, giá hiện tại, trạng thái phiên,
     * lịch sử đặt giá và danh sách người theo dõi trong vùng khóa an toàn đa luồng.
     *
     * @param persistedEndsAt      thời điểm kết thúc phiên đã lưu trong cơ sở dữ liệu
     * @param persistedCurrentPrice mức giá hiện tại đã lưu của phiên đấu giá
     * @param persistedStatus      trạng thái hoạt động đã lưu của phiên đấu giá
     * @param persistedBids        danh sách lịch sử các lượt đặt giá {@link Bid} đã lưu
     * @param persistedFollowerIds tập hợp mã người dùng đang theo dõi phiên đấu giá
     */
    public void restoreFromPersistence(
            Instant persistedEndsAt,
            double persistedCurrentPrice,
            AuctionStatus persistedStatus,
            List<Bid> persistedBids,
            Set<String> persistedFollowerIds) {
        lock.lock();
        try {
            this.endsAt = Objects.requireNonNull(persistedEndsAt, "persistedEndsAt");
            this.currentPrice = persistedCurrentPrice;
            this.status = Objects.requireNonNull(persistedStatus, "persistedStatus");
            this.bids.clear();
            if (persistedBids != null) {
                this.bids.addAll(persistedBids);
            }
            this.followerIds.clear();
            if (persistedFollowerIds != null) {
                this.followerIds.addAll(persistedFollowerIds);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Lấy bản sao bất biến chứa danh sách mã người dùng đang theo dõi phiên đấu giá.
     * Thao tác được bảo vệ bởi khóa đồng thời để đảm bảo tính nhất quán dữ liệu.
     *
     * @return tập hợp chỉ đọc ({@link Set}) chứa các mã định danh người theo dõi phiên
     */
    public Set<String> getFollowerIds() {
        lock.lock();
        try {
            return Set.copyOf(followerIds);
        } finally {
            lock.unlock();
        }
    }
}
