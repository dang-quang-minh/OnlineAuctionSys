package com.auction.app.common.dto;

import java.io.Serializable;
import java.util.Objects;

// Bản ghi giúp đóng gói kết quả đăng nhập của người dùng (server -> client)

public record LoginResultDTO(boolean success, String message, String userId, String role) implements Serializable {

    public LoginResultDTO(boolean success, String message) {
        this(success, message, null, null);
    }

}
