package com.auction.app.common.dto;

// Bản ghi giúp đóng gói kết quả đăng ký tài khoản (server -> client)

public record RegisterResultDTO(boolean success, String message) {
}
