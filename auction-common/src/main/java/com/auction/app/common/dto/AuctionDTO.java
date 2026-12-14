package com.auction.app.common.dto;

import com.auction.app.common.model.AuctionStatus;
import java.io.Serializable;
import java.time.Instant;

// Bản ghi dùng để đóng gói thông tin của phiên đấu giá (server -> client)

public record AuctionDTO(String auctionId, String productName, double currentPrice,
                         AuctionStatus status, Instant endsAt, String winnerBidderId,
                         int bidCount) implements Serializable {
    public AuctionDTO(
            String auctionId,
            String productName,
            double currentPrice,
            AuctionStatus status,
            Instant endsAt,
            String winnerBidderId) {
        this(auctionId, productName, currentPrice, status, endsAt, winnerBidderId, 0);
    }
}