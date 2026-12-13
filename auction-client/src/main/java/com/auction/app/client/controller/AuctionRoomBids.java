package com.auction.app.client.controller;

import com.auction.app.common.dto.BidDTO;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Combines a room snapshot with live bid events that may arrive in either order.
 */
final class AuctionRoomBids {
    private final Map<String, BidDTO> bids = new HashMap<>();
    private double currentPrice;

    AuctionRoomBids(double currentPrice) {
        this.currentPrice = currentPrice;
    }

    boolean updatePrice(double price) {
        if (Double.isFinite(price) && price > currentPrice) {
            currentPrice = price;
            return true;
        }
        return false;
    }

    boolean add(BidDTO bid) {
        return bid.bidId() != null && bids.putIfAbsent(bid.bidId(), bid) == null;
    }

    void addAll(List<BidDTO> values) {
        values.forEach(this::add);
    }

    List<BidDTO> inDescendingPriceOrder() {
        return bids.values().stream()
                .sorted(Comparator.comparingDouble(BidDTO::amount).reversed())
                .toList();
    }

    List<BidDTO> inChronologicalOrder() {
        return bids.values().stream()
                .sorted(Comparator.comparing(
                                BidDTO::bidTime,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(BidDTO::bidId))
                .toList();
    }
}
