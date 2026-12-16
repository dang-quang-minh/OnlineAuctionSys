package com.auction.app.common.dto;

// Bản ghi giúp đóng gói thông tin đăng nhập của người dùng nhập vào (client -> server)

public record LoginDTO(String username, String password) {
}