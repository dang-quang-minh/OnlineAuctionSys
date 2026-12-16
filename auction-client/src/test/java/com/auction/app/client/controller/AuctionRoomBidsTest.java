package com.auction.app.client.controller;

import com.auction.app.common.dto.BidDTO;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuctionRoomBidsTest {
    // Dữ liệu ảnh chụp (Snapshot) từ phản hồi tải chi tiết phiên đến trễ hơn sự kiện trực tiếp (Live Event).
    // Đảm bảo vẫn giữ đủ cả 2 lượt đặt giá và giá trần hiện tại tuyệt đối không bị tụt ngược về mức thấp hơn.
    @Test
    void snapshotAfterLiveEventPreservesBothBidsAndDoesNotLowerPrice() {
        AuctionRoomBids room = new AuctionRoomBids(100);
        BidDTO earlier = new BidDTO("bid-1", "auction", "bidder-1", 120, Instant.EPOCH);
        BidDTO later = new BidDTO("bid-2", "auction", "bidder-2", 150, Instant.EPOCH);

        assertTrue(room.updatePrice(later.amount()));
        assertTrue(room.add(later));
        assertFalse(room.updatePrice(120));
        room.addAll(List.of(earlier));

        assertEquals(List.of(later, earlier), room.inDescendingPriceOrder());
        assertFalse(room.updatePrice(140));
        assertTrue(room.updatePrice(160));
    }

    // Chống trùng lặp dữ liệu (Idempotency / Deduplication)
    // khi cùng một lượt đặt giá (cùng bidId) được nhận từ nhiều nguồn khác nhau (Snapshot, Broadcast NEW_BID
    // và phản hồi trực tiếp BID_RESULT).
    @Test
    void bidReceivedFromSnapshotEventAndResponseAppearsOnce() {
        AuctionRoomBids room = new AuctionRoomBids(100);
        BidDTO bid = new BidDTO("bid-1", "auction", "bidder", 120, Instant.EPOCH);

        room.addAll(List.of(bid));
        assertFalse(room.add(bid));
        assertEquals(List.of(bid), room.inDescendingPriceOrder());
    }

    // Các gói tin mạng đến sai thứ tự thời gian (Out-of-order delivery) vẫn phải được sắp xếp chuẩn theo trục thời gian
    // để vẽ biểu đồ biến động giá (LineChart).
    @Test
    void chronologicalOrderSupportsChartEvenWhenBidsArriveOutOfOrder() {
        AuctionRoomBids room = new AuctionRoomBids(100);
        BidDTO later = new BidDTO("bid-2", "auction", "bidder-2", 150, Instant.EPOCH.plusSeconds(20));
        BidDTO earlier = new BidDTO("bid-1", "auction", "bidder-1", 120, Instant.EPOCH.plusSeconds(10));

        room.add(later);
        room.add(earlier);

        assertEquals(List.of(earlier, later), room.inChronologicalOrder());
    }
}
