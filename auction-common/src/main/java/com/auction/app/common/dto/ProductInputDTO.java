package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói thông tin được cung cấp để tạo sản phẩm (client -> server)

public record ProductInputDTO(
        String type,
        String name,
        double startingPrice,
        String artist,
        String origin,
        Integer manufacturingYear) implements Serializable {
}
