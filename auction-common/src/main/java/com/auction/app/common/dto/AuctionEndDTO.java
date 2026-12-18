package com.auction.app.common.dto;

import java.time.Instant;

// Bản ghi dùng để đóng gói kết quả của phiên đấu giá (server -> client)

public record AuctionEndDTO(String auctionId, String winnerBidderId,
                            double finalPrice, Instant endedAt, String winnerUsername) {
    public AuctionEndDTO(String auctionId, String winnerBidderId,
                         double finalPrice, Instant endedAt) {
        this(auctionId, winnerBidderId, finalPrice, endedAt, null);
    }

    /** Trả về tên đăng nhập người thắng để hiển thị; dự phòng mã người dùng nếu chưa có username. */
    public String displayWinner() {
        return winnerUsername != null && !winnerUsername.isBlank() ? winnerUsername : winnerBidderId;
    }
}
