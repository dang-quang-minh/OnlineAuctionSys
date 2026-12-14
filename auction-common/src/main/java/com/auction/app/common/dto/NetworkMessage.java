package com.auction.app.common.dto;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

public final class NetworkMessage implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    public static final String LOGIN = "LOGIN";
    public static final String LOGIN_RESULT = "LOGIN_RESULT";
    public static final String REGISTER = "REGISTER";
    public static final String REGISTER_RESULT = "REGISTER_RESULT";
    public static final String AUCTION_LIST = "AUCTION_LIST";
    public static final String AUCTION_DETAIL = "AUCTION_DETAIL";
    public static final String AUCTION_DETAIL_RESULT = "AUCTION_DETAIL_RESULT";
    public static final String PLACE_BID = "PLACE_BID";
    public static final String BID_RESULT = "BID_RESULT";
    public static final String NEW_BID = "NEW_BID";
    public static final String AUCTION_ENDED = "AUCTION_ENDED";
    public static final String PRODUCT_LIST = "PRODUCT_LIST";
    public static final String PRODUCT_LIST_RESULT = "PRODUCT_LIST_RESULT";
    public static final String PRODUCT_CREATE = "PRODUCT_CREATE";
    public static final String PRODUCT_UPDATE = "PRODUCT_UPDATE";
    public static final String PRODUCT_DELETE = "PRODUCT_DELETE";
    public static final String PRODUCT_RESULT = "PRODUCT_RESULT";
    public static final String ERROR = "ERROR";
    public static final String CREATE_AUCTION = "CREATE_AUCTION";
    public static final String CREATE_AUCTION_RESULT = "CREATE_AUCTION_RESULT";
    public static final String USER_LIST = "USER_LIST";
    public static final String USER_LIST_RESULT = "USER_LIST_RESULT";
    public static final String USER_LOCK = "USER_LOCK";
    public static final String USER_LOCK_RESULT = "USER_LOCK_RESULT";
    public static final String USER_UNLOCK = "USER_UNLOCK";
    public static final String USER_UNLOCK_RESULT = "USER_UNLOCK_RESULT";
    public static final String AUCTION_CANCEL = "AUCTION_CANCEL";
    public static final String AUCTION_CANCEL_RESULT = "AUCTION_CANCEL_RESULT";
    public static final String PAYMENT_REQUEST = "PAYMENT_REQUEST";
    public static final String PAYMENT_RESULT = "PAYMENT_RESULT";
    public static final String USER_LIST = "USER_LIST";
    public static final String USER_LIST_RESULT = "USER_LIST_RESULT";

    // Loại dữ liệu cần giao tiếp
    private final String type;

    // Đối tượng tương ứng với loại dữ liệu type
    private final Serializable payload;

    public NetworkMessage(String type, Serializable payload) {
        this.type = Objects.requireNonNull(type, "type");
        this.payload = Objects.requireNonNull(payload, "payload");
    }

    // Đảm bảo đối tượng không bị chỉnh sửa khi truyền dữ liệu

    public String getType() {
        return type;
    }

    public Serializable getPayload() {
        return payload;
    }
}
