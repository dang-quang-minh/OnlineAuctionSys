package com.auction.app.common.dto;

// Bản ghi dùng để đóng gói thông tin của một yêu cầu tạo phiên đấu giá

public record CreateAuctionRequestDTO(
        String productId,
        long durationMinutes
) {
}