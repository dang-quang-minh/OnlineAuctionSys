package com.auction.app.common.dto;

// Bản ghi giúp đóng gói kết quả thanh toán của người dùng (server -> client)

public record PaymentResultDTO(
        String auctionId,
        boolean success,
        String message
) {
}
