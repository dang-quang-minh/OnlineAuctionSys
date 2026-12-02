package com.auction.app.common.dto;

import java.io.Serializable;

/**
 * Yêu cầu thanh toán từ người chiến thắng đấu giá gửi lên server.
 */
public record PaymentRequestDTO (
        String auctionId
) implements Serializable {
}
