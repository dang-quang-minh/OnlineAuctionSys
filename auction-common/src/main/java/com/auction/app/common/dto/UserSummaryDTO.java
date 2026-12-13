package com.auction.app.common.dto;

import java.io.Serializable;

/**
 * Tóm tắt thông tin tài khoản phục vụ quản trị viên (server -> client).
 */
public record UserSummaryDTO(
        String userId,
        String username,
        String email,
        String role,
        boolean active) implements Serializable {
}
