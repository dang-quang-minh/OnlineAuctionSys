package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói kết quả đăng nhập của người dùng (server -> client)

public record PaymentResultDTO(
        String auctionId,
        boolean success,
        String message
) implements Serializable {
}
