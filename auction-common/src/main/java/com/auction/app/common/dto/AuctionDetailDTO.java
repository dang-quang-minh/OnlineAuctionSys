package com.auction.app.common.dto;

import java.io.Serializable;
import java.util.List;

// Bản ghi dùng để đóng gói phiên đấu giá cùng với các thông tin liên quan (server -> client)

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