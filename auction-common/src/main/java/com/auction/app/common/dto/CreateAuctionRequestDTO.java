package com.auction.app.common.dto;

import java.io.Serial;
import java.io.Serializable;

// Bản ghi dùng để đóng gói thông tin của một yêu cầu tạo phiên đấu giá

public record CreateAuctionRequestDTO(
        String productId,
        long durationMinutes
) implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
}