package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói yêu cầu đăng ký tài khoản (client -> server)

public record RegisterRequestDTO(String username, String email, String password, String role)
        implements Serializable {
}
