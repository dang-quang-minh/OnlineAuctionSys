package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói kết quả tạo sản phẩm (server -> client)

public record ProductResultDTO(
        String productId,
        boolean success,
        String message) implements Serializable {
}