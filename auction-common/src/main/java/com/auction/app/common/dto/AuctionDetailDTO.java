package com.auction.app.common.dto;

import java.io.Serializable;
import java.util.List;

/**
 * Thông tin chi tiết của một phiên đấu giá bao gồm cả thông tin phiên, sản phẩm, người bán và lịch sử đặt giá.
 */
public record AuctionDetailDTO(
        AuctionDTO auction,
        ProductDetailDTO product,
        String sellerUsername,
        List<BidDTO> bids) implements Serializable {

    public AuctionDetailDTO {
        bids = bids == null ? List.of() : List.copyOf(bids);
    }

    public AuctionDetailDTO(AuctionDTO auction, ProductDetailDTO product, String sellerUsername) {
        this(auction, product, sellerUsername, List.of());
    }
}