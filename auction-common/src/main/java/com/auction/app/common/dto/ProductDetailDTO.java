package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói thông tin của sản phẩm (server -> client)

public record ProductDetailDTO(
        String productId,
        String sellerId,
        String type,
        String name,
        double startingPrice,
        String artist,
        String origin,
        Integer manufacturingYear) implements Serializable {
}

