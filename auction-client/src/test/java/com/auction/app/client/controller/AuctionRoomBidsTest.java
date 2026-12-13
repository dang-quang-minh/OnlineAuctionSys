package com.auction.app.client.controller;

import com.auction.app.common.dto.BidDTO;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuctionRoomBidsTest {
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

    @Test
    void bidReceivedFromSnapshotEventAndResponseAppearsOnce() {
        AuctionRoomBids room = new AuctionRoomBids(100);
        BidDTO bid = new BidDTO("bid-1", "auction", "bidder", 120, Instant.EPOCH);

        room.addAll(List.of(bid));
        assertFalse(room.add(bid));
        assertEquals(List.of(bid), room.inDescendingPriceOrder());
    }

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
