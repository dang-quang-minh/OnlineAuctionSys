package com.auction.app.common.dto;

// Bản ghi dùng để đóng gói yêu cầu tạo phiên đấu giá mới (client -> server)
public record AuctionCreateDTO(String productId, double startingPrice,
                               long durationSeconds) {
}
