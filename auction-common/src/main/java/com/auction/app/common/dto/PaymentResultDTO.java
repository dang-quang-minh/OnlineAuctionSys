package com.auction.app.common.dto;

import java.io.Serializable;

/**
 * Kết quả thanh toán trả từ server trả về cho cilent.
 */
public record PaymentResultDTO(
        String auctionId,
        boolean success,
        String message
) implements Serializable {
}
