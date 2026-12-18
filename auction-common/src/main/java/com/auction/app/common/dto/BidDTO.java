// BidDTO.java
package com.auction.app.common.dto;

import java.time.Instant;

// Bản ghi dùng để đóng gói thông tin của một lần đặt giá hoàn chỉnh (server -> client)

public record BidDTO(String bidId, String auctionId, String bidderId,
                     double amount, Instant bidTime, String bidderUsername) {
    public BidDTO(String bidId, String auctionId, String bidderId,
                  double amount, Instant bidTime) {
        this(bidId, auctionId, bidderId, amount, bidTime, null);
    }

    /** Trả về tên đăng nhập để hiển thị trên UI; dự phòng mã người dùng nếu chưa có username. */
    public String displayBidder() {
        return bidderUsername != null && !bidderUsername.isBlank() ? bidderUsername : bidderId;
    }
}