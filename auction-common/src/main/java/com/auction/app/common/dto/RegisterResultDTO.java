package com.auction.app.common.dto;

import java.io.Serializable;

// Bản ghi giúp đóng gói kết quả đăng ký tài khoản (server -> client)

public record RegisterResultDTO(boolean success, String message) implements Serializable {
}
