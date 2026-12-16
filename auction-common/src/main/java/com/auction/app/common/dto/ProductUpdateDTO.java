package com.auction.app.common.dto;

// Bản ghi giúp đóng gói sản phẩm đã cập nhật để ghi đè sản phẩm cũ

public record ProductUpdateDTO(
        String productId,
        ProductInputDTO product) {
}