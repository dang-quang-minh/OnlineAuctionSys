package com.auction.app.common.dto;

import java.io.Serializable;

/**
 * Thông tin chi tiết của một phiên đấu giá bao gồm cả thông tin phiên, sản phẩm và người bán.
 */
public record AuctionDetailDTO(
        AuctionDTO auction,
        ProductDetailDTO product,
        String sellerUsername) implements Serializable {
}
