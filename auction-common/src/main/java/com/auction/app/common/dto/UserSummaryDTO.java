package com.auction.app.common.dto;

import java.io.Serial;
import java.io.Serializable;

/**
 * Dữ liệu tóm tắt tài khoản người dùng phục vụ trang quản trị.
 */
public record UserSummaryDTO(
        String userId,
        String username,
        String email,
        String role,
        boolean active) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
