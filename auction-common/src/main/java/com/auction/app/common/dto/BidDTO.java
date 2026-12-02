// BidDTO.java
package com.auction.app.common.dto;

import java.io.Serializable;
import java.time.Instant;

// Bản ghi dùng để đóng gói thông tin của một lần đặt giá hoàn chỉnh (server -> client)

public record BidDTO(String bidId, String auctionId, String bidderId,
                     double amount, Instant bidTime) implements Serializable {
}