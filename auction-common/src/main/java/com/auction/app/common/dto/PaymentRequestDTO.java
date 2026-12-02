package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói yêu cầu thanh toán của người dùng (client -> server)

public record PaymentRequestDTO (
        String auctionId
) implements Serializable {
}
