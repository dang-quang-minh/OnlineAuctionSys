package com.auction.app.common.dto;

/**
 * Dữ liệu tóm tắt tài khoản người dùng phục vụ trang quản trị.
 */
public record UserSummaryDTO(
        String userId,
        String username,
        String email,
        String role,
        boolean active) {
}
