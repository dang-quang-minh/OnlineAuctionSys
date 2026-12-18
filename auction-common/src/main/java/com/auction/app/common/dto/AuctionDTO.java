package com.auction.app.common.dto;

import com.auction.app.common.model.AuctionStatus;
import java.time.Instant;

// Bản ghi dùng để đóng gói thông tin của phiên đấu giá (server -> client)

public record AuctionDTO(String auctionId, String productName, double currentPrice,
                         AuctionStatus status, Instant endsAt, String winnerBidderId,
                         int bidCount, String winnerUsername) {
    public AuctionDTO(
            String auctionId,
            String productName,
            double currentPrice,
            AuctionStatus status,
            Instant endsAt,
            String winnerBidderId) {
        this(auctionId, productName, currentPrice, status, endsAt, winnerBidderId, 0, null);
    }

    public AuctionDTO(
            String auctionId,
            String productName,
            double currentPrice,
            AuctionStatus status,
            Instant endsAt,
            String winnerBidderId,
            int bidCount) {
        this(auctionId, productName, currentPrice, status, endsAt, winnerBidderId, bidCount, null);
    }

    /** Trả về tên đăng nhập người thắng để hiển thị; dự phòng mã người dùng nếu chưa có username. */
    public String displayWinner() {
        return winnerUsername != null && !winnerUsername.isBlank() ? winnerUsername : winnerBidderId;
    }
}