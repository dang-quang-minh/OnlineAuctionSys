package com.auction.app.server.service;

import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.exception.AuctionClosedException;
import com.auction.app.common.exception.InvalidBidException;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.Bid;
import com.auction.app.common.model.user.User;
import com.auction.app.common.observer.Observer;
import com.auction.app.common.observer.Subject;
import com.auction.app.common.dto.PaymentResultDTO;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Điều phối phiên đấu giá; luật đặt giá và khóa thuộc về {@link Auction}.
 * Gọi {@link #close()} khi dừng server để hủy các lịch đóng phiên còn lại.
 */
public final class AuctionManager implements Subject, AutoCloseable {

    private static final System.Logger LOGGER = System.getLogger(AuctionManager.class.getName());
    private static final long OPEN_RECHECK_DELAY_NANOS = TimeUnit.MILLISECONDS.toNanos(100);
    private static final Duration PAYMENT_TIMEOUT = Duration.ofMinutes(1);

    private final ConcurrentMap<String, Auction> auctions = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, User> users = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, AuctionEvents> auctionEvents = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Observer> observers = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final Object lifecycleLock = new Object();
    private volatile boolean closed;

    private AuctionManager() {
        this(Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "auction-deadlines");
            thread.setDaemon(true);
            return thread;
        }), Clock.systemUTC());
    }

    // Cho test dùng clock/scheduler xác định, không phải chờ thời gian thực.
    AuctionManager(ScheduledExecutorService scheduler, Clock clock) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private static final class InstanceHolder {
        private static final AuctionManager INSTANCE = new AuctionManager();
    }

    public static AuctionManager getInstance() {
        return InstanceHolder.INSTANCE;
    }

    /**
     * Tạo một instance {@link AuctionManager} độc lập với singleton mặc định.
     * Dùng cho {@code ServerLauncher} khi khởi chạy nhiều vòng đời server liên tiếp
     * hoặc chạy kiểm thử tắt/mở lại server mà không đụng trạng thái cũ trên RAM.
     *
     * @return đối tượng {@link AuctionManager} mới có bộ lập lịch (scheduler) riêng
     */
    public static AuctionManager createNew() {
        return new AuctionManager();
    }

    // Giữ API quản lý user hiện có; Job 2 không triển khai đăng nhập.
    public void registerUser(User user) {
        if (user != null) {
            users.put(user.getId(), user);
        }
    }

    public User getUserById(String id) {
        return users.get(Objects.requireNonNull(id, "id"));
    }

    /** Tra tên đăng nhập từ mã người dùng đã đăng ký trong manager (trả về null nếu chưa có). */
    public String resolveUsername(String userId) {
        if (userId == null || userId.isBlank()) {
            return null;
        }
        User user = users.get(userId);
        return user != null ? user.getUsername() : null;
    }

    /**
     * Đăng ký phiên và lịch đóng; không ghi đè phiên có cùng ID.
     */
    public Auction createAuction(Auction auction) {
        return createAuction(auction, pending -> {
        });
    }

    /**
     * Đăng ký phiên sau khi bước chuẩn bị đã thành công. Bước này có thể ghi phiên mới xuống file
     * trong khi các client khác chưa nhìn thấy phiên.
     */
    public Auction createAuction(Auction auction, Consumer<Auction> beforePublish) {
        Objects.requireNonNull(auction, "auction");
        Objects.requireNonNull(beforePublish, "beforePublish");
        String auctionId = requireAuctionId(auction.getAuctionId());
        Instant endsAt = Objects.requireNonNull(auction.getEndsAt(), "auction.endsAt");

        synchronized (lifecycleLock) {
            ensureOpen();
            if (auctions.containsKey(auctionId)) {
                throw new IllegalArgumentException("Phiên đấu giá đã tồn tại: " + auctionId);
            }

            AuctionStatus currentStatus = auction.getStatus();
            ScheduledFuture<?> deadline = null;
            if (currentStatus == AuctionStatus.OPEN || currentStatus == AuctionStatus.RUNNING) {
                deadline = scheduler.schedule(
                        () -> finishAuction(auction), delayUntil(endsAt), TimeUnit.NANOSECONDS);
            } else if (currentStatus == AuctionStatus.FINISHED) {
                Instant paymentDeadline = endsAt.plus(PAYMENT_TIMEOUT);
                deadline = scheduler.schedule(
                        () -> cancelUnpaidAuction(auction), delayUntil(paymentDeadline), TimeUnit.NANOSECONDS);
            }

            try {
                beforePublish.accept(auction);
            } catch (RuntimeException exception) {
                deadline.cancel(false);
                throw exception;
            }
            auctions.put(auctionId, auction);
        }
        return auction;
    }

    // Sản phẩm chỉ được mang lên sàn nếu chưa từng có trong auctions
    // hoặc tất cả các phiên từng mở cho sản phẩm đó đều có trạng thái CANCELED.
    public boolean isProductUnavailableForAuction(String productId) {
        if (productId == null || productId.isBlank()) {
            return false;
        }
        return auctions.values().stream()
                .filter(existing -> existing.getProduct() != null
                        && productId.equals(existing.getProduct().getId()))
                .anyMatch(existing -> existing.getStatus() != AuctionStatus.CANCELED);
    }
    // Trả về nhãn trạng thái hiển thị của sản phẩm trên sàn đấu giá.
    public String getProductListingStatus(String productId) {
        if (productId == null || productId.isBlank()) {
            return "Chưa lên sàn";
        }
        boolean isActive = false;
        boolean isSold = false;
        for (Auction existing : auctions.values()) {
            if (existing.getProduct() == null || !productId.equals(existing.getProduct().getId())) {
                continue;
            }
            AuctionStatus status = existing.getStatus();
            if (status == AuctionStatus.OPEN || status == AuctionStatus.RUNNING) {
                isActive = true;
            } else if (status == AuctionStatus.FINISHED || status == AuctionStatus.PAID) {
                isSold = true;
            }
        }
        if (isActive) {
            return "Đã lên sàn";
        }
        if (isSold) {
            return "Đã bán";
        }
        return "Chưa lên sàn";
    }

    public Optional<Auction> getAuction(String auctionId) {
        return Optional.ofNullable(auctions.get(requireAuctionId(auctionId)));
    }

    /**
     * Snapshot độc lập với map nội bộ, giữ kiểu trả về của API cũ.
     */
    public ConcurrentHashMap<String, Auction> getAllAuctions() {
        return new ConcurrentHashMap<>(auctions);
    }

    /**
     * Snapshot không sửa được; chỉ lọc OPEN/RUNNING, không sao chép model.
     */
    public Map<String, Auction> getActiveAuctions() {
        Map<String, Auction> activeAuctions = new HashMap<>();
        auctions.forEach((auctionId, auction) -> {
            AuctionStatus status = auction.getStatus();
            if (status == AuctionStatus.OPEN || status == AuctionStatus.RUNNING) {
                activeAuctions.put(auctionId, auction);
            }
        });
        return Map.copyOf(activeAuctions);
    }

    /**
     * Lấy danh sách các phiên đấu giá có thể hiển thị trên giao diện người dùng.
     *
     * <p>Bao gồm các phiên đang mở ({@link AuctionStatus#OPEN}), đang diễn ra
     * ({@link AuctionStatus#RUNNING}), đã kết thúc chờ thanh toán
     * ({@link AuctionStatus#FINISHED}) và đã thanh toán ({@link AuctionStatus#PAID});
     * loại bỏ các phiên đã bị hủy hoặc không hợp lệ.</p>
     *
     * @return bản đồ bất biến ánh xạ mã phiên đấu giá tới đối tượng {@link Auction} tương ứng
     */
    public Map<String, Auction> getVisibleAuctions() {
        Map<String, Auction> visibleAuctions = new HashMap<>();
        auctions.forEach((auctionId, auction) -> {
            AuctionStatus status = auction.getStatus();
            if (status == AuctionStatus.OPEN
                    || status == AuctionStatus.RUNNING
                    || status == AuctionStatus.FINISHED
                    || status == AuctionStatus.PAID) {
                visibleAuctions.put(auctionId, auction);
            }
        });
        return Map.copyOf(visibleAuctions);
    }

    /**
     * Theo mẫu Observer, {@link AuctionManager} là Subject phát {@code NEW_BID} cho bên đăng ký.
     * Mỗi sự kiện lấy từ chính bid mà model trả về. Khi hạn chót đổi, gửi tiếp {@code AUCTION_LIST}
     * với payload {@code REFRESH} để client biết cần tải lại. Các nhánh lỗi dừng trước bước phát sự kiện.
     *
     * @throws InvalidBidException      nếu giá không hợp lệ
     * @throws AuctionClosedException   nếu phiên không nhận bid hoặc đã tới hạn
     * @throws IllegalArgumentException nếu ID rỗng, không tồn tại, không khớp hoặc bidderId rỗng
     * @throws NullPointerException     nếu request hoặc bidderId là null
     * @throws IllegalStateException    nếu Manager đã dừng
     */
    public BidDTO processBid(String auctionId, BidRequestDTO request)
            throws InvalidBidException, AuctionClosedException {
        ensureOpen();
        requireAuctionId(auctionId);
        Objects.requireNonNull(request, "request");
        if (!auctionId.equals(request.auctionId())) {
            throw new IllegalArgumentException("auctionId không khớp với yêu cầu đặt giá.");
        }
        Auction auction = getAuction(auctionId).orElseThrow(
                () -> new IllegalArgumentException("Không tìm thấy phiên đấu giá: " + auctionId));

        AuctionEvents events = auctionEvents.computeIfAbsent(auctionId, ignored -> new AuctionEvents());
        BidDTO result;
        PendingEvent pending;
        boolean drain;
        synchronized (events) {
            // Cùng khóa theo phiên với timer để xếp thông báo theo thứ tự biến đổi trạng thái.
            Instant previousDeadline = auction.getEndsAt();
            Bid bid = auction.placeBid(request.amount(), request.bidderId(), clock);
            result = new BidDTO(
                    bid.getBidId(),
                    auctionId,
                    bid.getBidderId(),
                    bid.getAmount(),
                    bid.getBidTime(),
                    resolveUsername(bid.getBidderId()));
            NetworkMessage newBid = new NetworkMessage(NetworkMessage.NEW_BID, result);
            pending = previousDeadline.equals(auction.getEndsAt())
                    ? new PendingEvent(newBid)
                    : new PendingEvent(newBid, new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
            drain = enqueue(events, pending);
        }
        deliver(events, pending, drain);
        return result;
    }

    private static final class PendingEvent {
        // NEW_BID và REFRESH của cùng một lần gia hạn được gửi liền theo thứ tự này.
        private final List<NetworkMessage> messages;
        // Báo cho luồng đang chờ khi cả nhóm thông báo đã đi qua observer.
        private final CountDownLatch delivered = new CountDownLatch(1);

        private PendingEvent(NetworkMessage... messages) {
            this.messages = List.of(messages);
        }
    }

    private static final class AuctionEvents {
        private final ArrayDeque<PendingEvent> queue = new ArrayDeque<>();
        private Thread dispatcher;
    }

    // Gọi trong synchronized(events), cùng với thao tác thay đổi phiên.
    private boolean enqueue(AuctionEvents events, PendingEvent event) {
        events.queue.addLast(event);
        if (events.dispatcher != null) {
            return false;
        }
        events.dispatcher = Thread.currentThread();
        return true;
    }

    private void deliver(AuctionEvents events, PendingEvent pending, boolean drain) {
        if (drain) {
            try {
                while (true) {
                    PendingEvent next;
                    synchronized (events) {
                        next = events.queue.pollFirst();
                        if (next == null) {
                            events.dispatcher = null;
                            return;
                        }
                    }
                    try {
                        // Gọi observer ngoài khóa hàng đợi vì callback có thể ghi dữ liệu hoặc gửi qua Socket.
                        next.messages.forEach(this::notifyObservers);
                    } finally {
                        next.delivered.countDown();
                    }
                }
            } finally {
                synchronized (events) {
                    if (events.dispatcher == Thread.currentThread()) {
                        events.dispatcher = null;
                        PendingEvent abandoned;
                        while ((abandoned = events.queue.pollFirst()) != null) {
                            abandoned.delivered.countDown();
                        }
                    }
                }
            }
        }

        synchronized (events) {
            // Observer có thể gọi lại processBid trên cùng luồng.
            if (events.dispatcher == Thread.currentThread()) {
                return;
            }
        }
        boolean interrupted = false;
        while (true) {
            try {
                pending.delivered.await();
                break;
            } catch (InterruptedException exception) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void registerObserver(Observer observer) {
        observers.addIfAbsent(Objects.requireNonNull(observer, "observer"));
    }

    @Override
    public void removeObserver(Observer observer) {
        observers.remove(observer);
    }

    @Override
    public void notifyObservers(NetworkMessage message) {
        Objects.requireNonNull(message, "message");
        for (Observer observer : observers) {
            try {
                observer.update(message);
            } catch (RuntimeException exception) {
                // Bid đã được nhận; một observer lỗi không được biến nó thành bid thất bại.
                LOGGER.log(System.Logger.Level.WARNING, "Không gửi được thông báo tới observer.", exception);
            }
        }
    }

    private long delayUntil(Instant endsAt) {
        Duration delay = Duration.between(clock.instant(), endsAt);
        if (delay.isNegative() || delay.isZero()) {
            return 0;
        }
        try {
            return delay.toNanos();
        } catch (ArithmeticException exception) {
            return Long.MAX_VALUE;
        }
    }

    private void finishAuction(Auction auction) {
        synchronized (lifecycleLock) {
            if (closed || auctions.get(auction.getAuctionId()) != auction) {
                return;
            }
        }
        AuctionEvents events = auctionEvents.computeIfAbsent(
                auction.getAuctionId(), ignored -> new AuctionEvents());
        PendingEvent pending;
        boolean drain;
        synchronized (events) {
            if (closed) {
                return;
            }
            AuctionStatus status = auction.getStatus();
            if (status == AuctionStatus.OPEN) {
                // Một phiên OPEN có thể được start trễ.
                scheduleDeadlineCheck(auction, true);
                return;
            }
            if (status != AuctionStatus.RUNNING) {
                return;
            }

            Instant now = clock.instant();
            if (!auction.finishIfDue(now)) {
                if (auction.getStatus() == AuctionStatus.RUNNING) {
                    // Timer cũ là mốc kiểm tra. Phiên vẫn chạy thì lập lịch theo hạn mới từ model.
                    scheduleDeadlineCheck(auction, false);
                }
                return;
            }
            AuctionStatus newStatus = auction.getStatus();
            if (newStatus == AuctionStatus.FINISHED) {
                // Có người thắng -> lập lịch tự động hủy sau 1 phút nếu người dùng không bấm Thanh toán.
                schedulePaymentTimeout(auction);
                String winnerBidderId = auction.getWinnerBidderId();
                AuctionEndDTO result = new AuctionEndDTO(
                        auction.getAuctionId(),
                        winnerBidderId,
                        auction.getCurrentPrice(),
                        now,
                        resolveUsername(winnerBidderId));
                pending = new PendingEvent(
                        new NetworkMessage(NetworkMessage.AUCTION_ENDED, result));
            } else {
                // Không có ai đặt giá -> đã chuyển thành CANCELED, gửi REFRESH để cập nhật bảng & mở khóa sản phẩm.
                pending = new PendingEvent(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
            }
            drain = enqueue(events, pending);
        }
        deliver(events, pending, drain);
    }

    //Đặt đồng hồ đếm ngược 1 phút.
    private void schedulePaymentTimeout(Auction auction) {
        synchronized (lifecycleLock) {
            if (!closed) {
                // Đổi thời hạn chờ thanh toán (1 phút) sang nano giây và hẹn giờ gọi cancelUnpaidAuction.
                long delayNanos = PAYMENT_TIMEOUT.toNanos();
                scheduler.schedule(() -> cancelUnpaidAuction(auction), delayNanos, TimeUnit.NANOSECONDS);
            }
        }
    }

    //Xử lý hủy phiên khi hết hạn 1 phút.
    private void cancelUnpaidAuction(Auction auction) {
        synchronized (lifecycleLock) {
            // Bỏ qua nếu server đã dừng hoặc phiên này không còn nằm trong danh sách quản lý.
            if (closed || auctions.get(auction.getAuctionId()) != auction) {
                return;
            }
        }
        // Lấy hàng đợi sự kiện riêng của phiên để đồng bộ thứ tự thay đổi trạng thái và gửi thông báo.
        AuctionEvents events = auctionEvents.computeIfAbsent(
                auction.getAuctionId(), ignored -> new AuctionEvents());
        PendingEvent pending;
        boolean drain;
        synchronized (events) {
            // Chỉ hủy khi phiên vẫn đang ở trạng thái FINISHED (nếu đã PAID hoặc CANCELED trước đó thì dừng).
            if (closed || auction.getStatus() != AuctionStatus.FINISHED) {
                return;
            }
            try {
                // Chuyển trạng thái phiên sang CANCELED để giải phóng sản phẩm về "Chưa lên sàn".
                auction.cancel();
            } catch (IllegalStateException exception) {
                return;
            }
            // Tạo sự kiện REFRESH và đưa vào hàng đợi để thông báo cho observer lưu snapshot & cập nhật Client.
            pending = new PendingEvent(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
            drain = enqueue(events, pending);
        }
        // Thực thi gửi thông báo ra ngoài vùng khóa sự kiện.
        deliver(events, pending, drain);
    }

    private void scheduleDeadlineCheck(Auction auction, boolean recheckOpenAuction) {
        synchronized (lifecycleLock) {
            if (!closed) {
                // Đọc hạn và tính thời gian chờ sau khi lấy khóa vòng đời của bộ lịch.
                long delay = recheckOpenAuction ? OPEN_RECHECK_DELAY_NANOS : delayUntil(auction.getEndsAt());
                scheduler.schedule(() -> finishAuction(auction), delay, TimeUnit.NANOSECONDS);
            }
        }
    }

    /**
     * Hủy một phiên đấu giá theo yêu cầu quản trị viên.
     */
    public void cancelAuction(String auctionId) {
        ensureOpen();
        Auction auction = getAuction(auctionId)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy phiên: " + auctionId));
        auction.cancelByAdmin();
        notifyObservers(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
    }

    /**
     * kiểm tra auctionId truyền vào có bị null hay chuỗi trắng hay không.
     */
    private static String requireAuctionId(String auctionId) {
        if (auctionId == null || auctionId.isBlank()) {
            throw new IllegalArgumentException("auctionId không được để trống.");
        }
        return auctionId;
    }

    /**
     * Kiểm tra xem server đang chạy hay đã gọi close()
     */
    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("AuctionManager đã dừng.");
        }
    }

    @Override
    public void close() {
        synchronized (lifecycleLock) {
            if (!closed) {
                closed = true;
                scheduler.shutdownNow();
            }
        }
    }

    /**
     * Xử lý phiên thanh toán cho người thắng cuộc.
     */
    public PaymentResultDTO processPayment(String auctionId, String payerId) {
        ensureOpen();
        requireAuctionId(auctionId);
        if (payerId == null || payerId.isBlank()) {
            return new PaymentResultDTO(auctionId, false, "Bạn cần đăng nhập để thanh toán.");
        }

        Auction auction = getAuction(auctionId).orElse(null);
        if (auction == null) {
            return new PaymentResultDTO(auctionId, false, "Không tìm thấy phiên đấu giá: " + auctionId);
        }

        Optional<Bid> winningBid = auction.getWinningBid();
        if (winningBid.isEmpty()) {
            return new PaymentResultDTO(auctionId, false, "Phiên đấu giá không có người thắng cuộc.");
        }

        if (!payerId.equals(winningBid.get().getBidderId())) {
            return new PaymentResultDTO(auctionId, false, "Chỉ người thắng đấu giá mới có quyền thanh toán.");
        }

        try {
            auction.markPaid();
            PaymentResultDTO result = new PaymentResultDTO(
                    auctionId,
                    true,
                    "Thanh toán thành công phiên " + auctionId + "."
            );
            notifyObservers(new NetworkMessage(NetworkMessage.PAYMENT_RESULT, result));
            notifyObservers(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
            return result;
        } catch (IllegalStateException exception) {
            return new PaymentResultDTO(auctionId, false, exception.getMessage());
        }
    }
}
