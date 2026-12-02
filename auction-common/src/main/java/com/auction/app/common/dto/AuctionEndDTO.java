package com.auction.app.common.dto;

import java.io.Serializable;
import java.time.Instant;

// Bản ghi dùng để đóng gói kết quả của phiên đấu giá (server -> client)

public record AuctionEndDTO(String auctionId, String winnerBidderId,
                            double finalPrice, Instant endedAt) implements Serializable {
}
