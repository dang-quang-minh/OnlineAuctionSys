package com.auction.app.common.dto;

// Bản ghi dùng để đóng gói thông tin của một yêu cầu đặt giá (client -> server)

public record BidRequestDTO(String auctionId, String bidderId, double amount) {
}