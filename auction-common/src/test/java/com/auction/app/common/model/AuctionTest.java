package com.auction.app.common.model;

import com.auction.app.common.exception.AuctionClosedException;
import com.auction.app.common.exception.InvalidBidException;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Seller;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuctionTest {

    private Auction auction;

    // Khởi tạo sản phẩm, người bán và phiên đấu giá mẫu trước mỗi kịch bản kiểm thử.
    @BeforeEach
    void setUp() {
        Product product = new Art("P001", "S001", "Laptop", 1_000_000, "Asus");
        Seller seller = new Seller(
                "S001",
                "NguyenVanA",
                "NVA001",
                "nguyenVanA01@gmail.com"
        );
        Instant endsAt = Instant.now().plusSeconds(10 * 60);

        auction = new Auction("AUC001", product, seller, endsAt);
    }

    // Kiểm tra phiên đấu giá mới khởi tạo có trạng thái mặc định là OPEN.
    @Test
    void shouldStartWithOpenStatus() {
        assertEquals(AuctionStatus.OPEN, auction.getStatus());
    }

    // Kiểm tra chuyển trạng thái phiên đấu giá từ OPEN sang RUNNING khi bắt đầu.
    @Test
    void shouldChangeStatusToRunning() {
        auction.start();

        assertEquals(AuctionStatus.RUNNING, auction.getStatus());
    }

    // Kiểm tra phiên chuyển sang FINISHED khi kết thúc và đã có ít nhất một lượt đặt giá.
    @Test
    void shouldChangeStatusToFinishedWhenHasBids() throws Exception {
        auction.start();
        auction.placeBid(1_200_000, "USER001");
        auction.finish();

        assertEquals(AuctionStatus.FINISHED, auction.getStatus());
    }

    // Kiểm tra phiên tự động chuyển sang CANCELED nếu kết thúc mà không có lượt đặt giá nào.
    @Test
    void shouldChangeStatusToCanceledWhenFinishedWithoutBids() {
        auction.start();
        auction.finish();

        assertEquals(AuctionStatus.CANCELED, auction.getStatus());
    }

    // Kiểm tra thanh toán thành công giúp chuyển trạng thái phiên từ FINISHED sang PAID.
    @Test
    void shouldChangeStatusToPaidWhenFinishedWithWinningBid() throws Exception {
        auction.start();
        auction.placeBid(1_200_000, "USER001");
        auction.finish();

        auction.markPaid();

        assertEquals(AuctionStatus.PAID, auction.getStatus());
    }

    // Từ chối thanh toán khi phiên kết thúc mà không có người đặt giá (đã tự động chuyển sang CANCELED).
    @Test
    void shouldRejectPaymentWhenFinishedWithoutWinningBid() {
        auction.start();
        auction.finish();

        assertThrows(
                IllegalStateException.class,
                () -> auction.markPaid()
        );

        assertEquals(AuctionStatus.CANCELED, auction.getStatus());
    }

    // Kiểm tra hủy phiên đấu giá đang ở trạng thái FINISHED sẽ chuyển sang CANCELED.
    @Test
    void shouldChangeStatusToCanceled() throws Exception {
        auction.start();
        auction.placeBid(1_200_000, "USER001");
        auction.finish();

        auction.cancel();

        assertEquals(AuctionStatus.CANCELED, auction.getStatus());
    }

    // Từ chối lượt đặt giá thấp hơn mức giá hiện tại và giữ nguyên lịch sử đặt giá.
    @Test
    void shouldRejectBidLowerThanCurrentPrice() {
        auction.start();

        assertThrows(
                InvalidBidException.class,
                () -> auction.placeBid(900_000, "USER001")
        );

        assertEquals(1_000_000.0, auction.getCurrentPrice(), 0.0);
        assertTrue(auction.getBidHistory().isEmpty());
    }

    // Từ chối lượt đặt giá bằng đúng mức giá hiện tại.
    @Test
    void shouldRejectBidEqualToCurrentPrice() {
        auction.start();

        assertThrows(
                InvalidBidException.class,
                () -> auction.placeBid(1_000_000, "USER001")
        );

        assertEquals(1_000_000.0, auction.getCurrentPrice(), 0.0);
        assertTrue(auction.getBidHistory().isEmpty());
    }

    // Chấp nhận lượt đặt giá hợp lệ, cập nhật giá hiện tại và lưu vào lịch sử.
    @Test
    void shouldAcceptValidBidAndUpdatePriceAndHistory() throws Exception {
        auction.start();

        auction.placeBid(1_200_000, "USER001");

        assertEquals(1_200_000.0, auction.getCurrentPrice(), 0.0);
        assertEquals(1, auction.getBidHistory().size());
    }

    // Từ chối đặt giá khi phiên mới ở trạng thái OPEN (chưa bắt đầu chạy).
    @Test
    void shouldRejectBidWhileAuctionIsOpen() {
        assertThrows(
                AuctionClosedException.class,
                () -> auction.placeBid(1_200_000, "USER001")
        );

        assertEquals(1_000_000.0, auction.getCurrentPrice(), 0.0);
        assertTrue(auction.getBidHistory().isEmpty());
    }

    // Từ chối đặt giá sau khi phiên đấu giá đã kết thúc.
    @Test
    void shouldRejectBidAfterAuctionFinishes() {
        auction.start();
        auction.finish();

        assertThrows(
                AuctionClosedException.class,
                () -> auction.placeBid(1_500_000, "USER001")
        );

        assertEquals(1_000_000.0, auction.getCurrentPrice(), 0.0);
        assertTrue(auction.getBidHistory().isEmpty());
    }

    // Xác định đúng lượt đặt giá cao nhất là người thắng cuộc.
    @Test
    void shouldReturnHighestBidAsWinner() throws Exception {
        auction.start();
        auction.placeBid(1_200_000, "USER001");
        auction.placeBid(1_300_000, "USER002");
        auction.placeBid(1_700_000, "USER003");

        Optional<Bid> winningBid = auction.getWinningBid();

        assertTrue(winningBid.isPresent());
        assertEquals("USER003", winningBid.orElseThrow().getBidderId());
        assertEquals(1_700_000.0, winningBid.orElseThrow().getAmount(), 0.0);
    }

    // Trả về Optional rỗng khi phiên chưa có lượt đặt giá nào.
    @Test
    void shouldReturnEmptyWhenThereAreNoBids() {
        assertTrue(auction.getWinningBid().isEmpty());
    }

    // Ngăn chặn bắt đầu lại một phiên đấu giá đang chạy (RUNNING).
    @Test
    void shouldRejectStartingAuctionTwice() {
        auction.start();

        assertThrows(
                IllegalStateException.class,
                () -> auction.start()
        );

        assertEquals(AuctionStatus.RUNNING, auction.getStatus());
    }

    // Ngăn chặn kết thúc phiên đấu giá khi phiên chưa bắt đầu (còn ở trạng thái OPEN).
    @Test
    void shouldRejectFinishingAuctionBeforeItStarts() {
        assertThrows(
                IllegalStateException.class,
                () -> auction.finish()
        );

        assertEquals(AuctionStatus.OPEN, auction.getStatus());
    }

    // Từ chối hủy phiên theo luồng hết hạn thanh toán khi phiên vẫn đang RUNNING.
    @Test
    void shouldRejectCancelingAuctionBeforeItFinishes() {
        auction.start();

        assertThrows(
                IllegalStateException.class,
                () -> auction.cancel()
        );

        assertEquals(AuctionStatus.RUNNING, auction.getStatus());
    }

    // Từ chối thanh toán khi phiên đấu giá chưa kết thúc (đang ở trạng thái RUNNING).
    @Test
    void shouldRejectPaymentBeforeAuctionFinishes() {
        auction.start();

        assertThrows(
                IllegalStateException.class,
                () -> auction.markPaid()
        );

        assertEquals(AuctionStatus.RUNNING, auction.getStatus());
    }

    // Kiểm thử đa luồng: 2 người cùng đặt 1 mức giá tại 1 thời điểm, chỉ 1 người thành công (tránh lost update).
    @Test
    void shouldHandleConcurrentBidsSafelyWithoutLostUpdate() throws Exception {
        auction.start();
        int threadCount = 2;
        java.util.concurrent.ExecutorService executor =
                java.util.concurrent.Executors.newFixedThreadPool(threadCount);
        java.util.concurrent.CountDownLatch startGate = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch doneGate = new java.util.concurrent.CountDownLatch(threadCount);
        java.util.concurrent.atomic.AtomicInteger successCount =
                new java.util.concurrent.atomic.AtomicInteger();

        // Cho 2 luồng cùng đặt đúng một mức giá vào cùng một thời điểm
        for (int i = 0; i < threadCount; i++) {
            final String bidderId = "USER_" + i;
            executor.submit(() -> {
                try {
                    startGate.await();
                    auction.placeBid(1_500_000, bidderId);
                    successCount.incrementAndGet();
                } catch (Exception ignored) {
                    // luồng đến sau sẽ bị từ chối với InvalidBidException
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown(); // Mở cổng cho cả 2 luồng chạy đồng loạt
        doneGate.await();
        executor.shutdown();

        assertEquals(1, successCount.get());
        assertEquals(1_500_000.0, auction.getCurrentPrice(), 0.0);
        assertEquals(1, auction.getBidHistory().size());
    }

    // Từ chối khởi tạo phiên đấu giá nếu thời gian kết thúc nằm ở quá khứ.
    @Test
    void shouldRejectCreatingAuctionWithPastEndTime() {
        Product product = new Art("P002", "S001", "Tranh", 1_000_000, "SonMai");
        Seller seller = new Seller("S001", "NguyenVanA", "NVA001", "a@gmail.com");

        assertThrows(
                IllegalArgumentException.class,
                () -> new Auction("AUC002", product, seller, Instant.now().minusSeconds(10))
        );
    }

    // Kiểm thử Anti-sniping: tự động gia hạn thời gian kết thúc khi có người đặt giá ở những giây cuối.
    @Test
    void shouldExtendEndTimeWhenBidPlacedNearDeadline() throws Exception {
        Product product = new Art("P003", "S001", "DongHo", 1_000_000, "Rolex");
        Seller seller = new Seller("S001", "NguyenVanA", "NVA001", "a@gmail.com");
        // Phiên chỉ còn 5 giây là kết thúc
        Instant originalEnd = Instant.now().plusSeconds(5);
        Auction nearEndAuction = new Auction("AUC003", product, seller, originalEnd);
        nearEndAuction.start();

        nearEndAuction.placeBid(1_200_000, "USER001");

        assertTrue(nearEndAuction.getEndsAt().isAfter(originalEnd));
    }
}