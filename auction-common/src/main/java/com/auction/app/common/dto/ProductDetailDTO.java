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
        Integer manufacturingYear,
        String auctionStatus) implements Serializable {

    // Constructor giữ tương thích ngược cho các nơi chỉ truyền 8 tham số
    public ProductDetailDTO(
            String productId,
            String sellerId,
            String type,
            String name,
            double startingPrice,
            String artist,
            String origin,
            Integer manufacturingYear) {
        this(productId, sellerId, type, name, startingPrice, artist, origin, manufacturingYear, "Chưa lên sàn");
    }
}