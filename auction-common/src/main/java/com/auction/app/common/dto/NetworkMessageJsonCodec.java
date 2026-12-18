package com.auction.app.common.dto;

import com.auction.app.common.model.AuctionStatus;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bộ mã hóa và giải mã {@link NetworkMessage} sang/từ JSON UTF-8 một dòng (newline-delimited).
 *
 * <p>Cấu trúc gói tin luôn có hai trường {@code type} và {@code payload}:
 * {@code {"type":"PLACE_BID","payload":{"auctionId":"A1","bidderId":"U1","amount":200.0}}}</p>
 */
public final class NetworkMessageJsonCodec {

    private NetworkMessageJsonCodec() {
    }

    /**
     * Mã hóa một {@link NetworkMessage} thành chuỗi JSON một dòng (không kèm ký tự '\n').
     *
     * @param message gói tin cần mã hóa
     * @return chuỗi JSON biểu diễn gói tin
     */
    public static String encode(NetworkMessage message) {
        Objects.requireNonNull(message, "message");
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", message.getType());
        envelope.put("payload", toJsonValue(message.getPayload()));
        return JsonValueCodec.write(envelope);
    }

    /**
     * Giải mã một dòng JSON thành {@link NetworkMessage} với đúng kiểu payload tương ứng với {@code type}.
     *
     * @param json chuỗi JSON nhận được từ socket
     * @return đối tượng {@link NetworkMessage} hợp lệ
     * @throws IllegalArgumentException nếu JSON sai cú pháp hoặc payload không đúng hợp đồng
     */
    public static NetworkMessage decode(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("Dòng JSON không được để trống.");
        }
        Object parsed = JsonValueCodec.parse(json);
        Map<String, Object> envelope = requireObject(parsed, "Envelope");
        String type = requireNonBlankString(envelope, "type", "Envelope");
        if (!envelope.containsKey("payload") || envelope.get("payload") == null) {
            throw new IllegalArgumentException("Payload " + type + " không được null.");
        }
        Object rawPayload = envelope.get("payload");
        Object payload = decodePayload(type, rawPayload);
        return new NetworkMessage(type, payload);
    }

    /**
     * Ghi một {@link NetworkMessage} dưới dạng một dòng JSON kết thúc bằng '\n' và flush ngay.
     *
     * @param writer  luồng ghi UTF-8 gắn với socket
     * @param message thông điệp cần gửi
     * @throws IOException nếu ghi ra socket thất bại
     */
    public static void writeMessage(Writer writer, NetworkMessage message) throws IOException {
        Objects.requireNonNull(writer, "writer");
        String json = encode(message);
        writer.write(json);
        writer.write('\n');
        writer.flush();
    }

    /**
     * Đọc một dòng JSON từ luồng đọc UTF-8 và giải mã thành {@link NetworkMessage}.
     * Trả về {@code null} nếu đầu kia đã đóng kết nối (EOF).
     *
     * @param reader luồng đọc UTF-8 gắn với socket
     * @return thông điệp đã giải mã, hoặc {@code null} khi EOF
     * @throws IOException nếu xảy ra lỗi I/O
     * @throws IllegalArgumentException nếu dòng nhận được không phải JSON hợp lệ
     */
    public static NetworkMessage readMessage(BufferedReader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        String line = reader.readLine();
        if (line == null) {
            return null;
        }
        return decode(line);
    }

    // Chuyển payload DTO hoặc kiểu cơ bản thành cấu trúc Map/List/primitive để JsonValueCodec ghi ra chuỗi.
    // Quy ước: Instant ghi theo chuẩn ISO-8601 UTC, Enum ghi theo tên hằng (.name()).
    private static Object toJsonValue(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean
                || value instanceof Integer || value instanceof Long
                || value instanceof Double || value instanceof Float) {
            return value;
        }
        if (value instanceof Instant instant) {
            return instant.toString();
        }
        if (value instanceof Enum<?> enumValue) {
            return enumValue.name();
        }
        if (value instanceof List<?> list) {
            List<Object> converted = new ArrayList<>(list.size());
            for (Object item : list) {
                converted.add(toJsonValue(item));
            }
            return converted;
        }
        // Nhóm DTO tài khoản và quản trị người dùng.
        if (value instanceof LoginDTO dto) {
            return mapOf("username", dto.username(), "password", dto.password());
        }
        if (value instanceof LoginResultDTO dto) {
            return mapOf(
                    "success", dto.success(),
                    "message", dto.message(),
                    "userId", dto.userId(),
                    "role", dto.role());
        }
        if (value instanceof RegisterRequestDTO dto) {
            return mapOf(
                    "username", dto.username(),
                    "email", dto.email(),
                    "password", dto.password(),
                    "role", dto.role());
        }
        if (value instanceof RegisterResultDTO dto) {
            return mapOf("success", dto.success(), "message", dto.message());
        }
        if (value instanceof UserSummaryDTO dto) {
            return mapOf(
                    "userId", dto.userId(),
                    "username", dto.username(),
                    "email", dto.email(),
                    "role", dto.role(),
                    "active", dto.active());
        }
        // Nhóm DTO phiên đấu giá và lượt đặt giá.
        if (value instanceof AuctionDTO dto) {
            return mapOf(
                    "auctionId", dto.auctionId(),
                    "productName", dto.productName(),
                    "currentPrice", dto.currentPrice(),
                    "status", dto.status() == null ? null : dto.status().name(),
                    "endsAt", dto.endsAt() == null ? null : dto.endsAt().toString(),
                    "winnerBidderId", dto.winnerBidderId(),
                    "bidCount", dto.bidCount(),
                    "winnerUsername", dto.winnerUsername());
        }
        if (value instanceof AuctionDetailDTO dto) {
            return mapOf(
                    "auction", toJsonValue(dto.auction()),
                    "product", toJsonValue(dto.product()),
                    "sellerUsername", dto.sellerUsername(),
                    "bids", toJsonValue(dto.bids()));
        }
        if (value instanceof AuctionCreateDTO dto) {
            return mapOf(
                    "productId", dto.productId(),
                    "startingPrice", dto.startingPrice(),
                    "durationSeconds", dto.durationSeconds());
        }
        if (value instanceof CreateAuctionRequestDTO dto) {
            return mapOf("productId", dto.productId(), "durationMinutes", dto.durationMinutes());
        }
        if (value instanceof AuctionEndDTO dto) {
            return mapOf(
                    "auctionId", dto.auctionId(),
                    "winnerBidderId", dto.winnerBidderId(),
                    "finalPrice", dto.finalPrice(),
                    "endedAt", dto.endedAt() == null ? null : dto.endedAt().toString(),
                    "winnerUsername", dto.winnerUsername());
        }
        if (value instanceof BidRequestDTO dto) {
            return mapOf(
                    "auctionId", dto.auctionId(),
                    "bidderId", dto.bidderId(),
                    "amount", dto.amount());
        }
        if (value instanceof BidDTO dto) {
            return mapOf(
                    "bidId", dto.bidId(),
                    "auctionId", dto.auctionId(),
                    "bidderId", dto.bidderId(),
                    "amount", dto.amount(),
                    "bidTime", dto.bidTime() == null ? null : dto.bidTime().toString(),
                    "bidderUsername", dto.bidderUsername());
        }
        // Nhóm DTO danh mục sản phẩm.
        if (value instanceof ProductInputDTO dto) {
            return mapOf(
                    "type", dto.type(),
                    "name", dto.name(),
                    "startingPrice", dto.startingPrice(),
                    "artist", dto.artist(),
                    "origin", dto.origin(),
                    "manufacturingYear", dto.manufacturingYear());
        }
        if (value instanceof ProductDetailDTO dto) {
            return mapOf(
                    "productId", dto.productId(),
                    "sellerId", dto.sellerId(),
                    "type", dto.type(),
                    "name", dto.name(),
                    "startingPrice", dto.startingPrice(),
                    "artist", dto.artist(),
                    "origin", dto.origin(),
                    "manufacturingYear", dto.manufacturingYear(),
                    "auctionStatus", dto.auctionStatus());
        }
        if (value instanceof ProductUpdateDTO dto) {
            return mapOf("productId", dto.productId(), "product", toJsonValue(dto.product()));
        }
        if (value instanceof ProductResultDTO dto) {
            return mapOf(
                    "productId", dto.productId(),
                    "success", dto.success(),
                    "message", dto.message());
        }
        // Nhóm DTO thanh toán phiên đấu giá.
        if (value instanceof PaymentRequestDTO dto) {
            return mapOf("auctionId", dto.auctionId());
        }
        if (value instanceof PaymentResultDTO dto) {
            return mapOf(
                    "auctionId", dto.auctionId(),
                    "success", dto.success(),
                    "message", dto.message());
        }
        throw new IllegalArgumentException(
                "Không hỗ trợ mã hóa JSON cho payload kiểu: " + value.getClass().getName());
    }

    // Dựa vào trường type của envelope để giải mã raw JSON sang đúng lớp DTO/List/String tương ứng.
    private static Object decodePayload(String type, Object raw) {
        return switch (type) {
            case NetworkMessage.LOGIN -> decodeLogin(raw, type);
            case NetworkMessage.LOGIN_RESULT -> decodeLoginResult(raw, type);
            case NetworkMessage.REGISTER -> decodeRegisterRequest(raw, type);
            case NetworkMessage.REGISTER_RESULT,
                 NetworkMessage.USER_LOCK_RESULT,
                 NetworkMessage.USER_UNLOCK_RESULT -> decodeRegisterResult(raw, type);
            case NetworkMessage.USER_LIST -> requireString(raw, type);
            case NetworkMessage.USER_LIST_RESULT -> decodeUserList(raw, type);
            case NetworkMessage.AUCTION_LIST -> decodeAuctionList(raw, type);
            case NetworkMessage.AUCTION_DETAIL -> requireString(raw, type);
            case NetworkMessage.AUCTION_DETAIL_RESULT -> decodeAuctionDetail(raw, type);
            case NetworkMessage.PLACE_BID -> decodeBidRequest(raw, type);
            case NetworkMessage.BID_RESULT -> decodeBid(raw, type);
            case NetworkMessage.NEW_BID -> raw instanceof String str ? str : decodeBid(raw, type);
            case NetworkMessage.AUCTION_ENDED -> decodeAuctionEnd(raw, type);
            case NetworkMessage.PRODUCT_LIST,
                 NetworkMessage.PRODUCT_DELETE,
                 NetworkMessage.USER_LOCK,
                 NetworkMessage.USER_UNLOCK,
                 NetworkMessage.AUCTION_CANCEL,
                 NetworkMessage.ERROR -> requireString(raw, type);
            case NetworkMessage.PRODUCT_LIST_RESULT -> decodeProductList(raw, type);
            case NetworkMessage.PRODUCT_CREATE -> decodeProductInput(raw, type);
            case NetworkMessage.PRODUCT_UPDATE -> decodeProductUpdate(raw, type);
            case NetworkMessage.PRODUCT_RESULT,
                 NetworkMessage.CREATE_AUCTION_RESULT,
                 NetworkMessage.AUCTION_CANCEL_RESULT -> decodeProductResult(raw, type);
            case NetworkMessage.CREATE_AUCTION -> decodeCreateAuctionRequest(raw, type);
            case NetworkMessage.PAYMENT_REQUEST -> decodePaymentRequest(raw, type);
            case NetworkMessage.PAYMENT_RESULT -> decodePaymentResult(raw, type);
            default -> {
                if (raw instanceof String str) {
                    yield str;
                }
                throw new IllegalArgumentException("Payload " + type + " không được hỗ trợ.");
            }
        };
    }

    private static LoginDTO decodeLogin(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new LoginDTO(optionalString(obj, "username", type), optionalString(obj, "password", type));
    }

    private static LoginResultDTO decodeLoginResult(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new LoginResultDTO(
                requireBoolean(obj, "success", type),
                optionalString(obj, "message", type),
                optionalString(obj, "userId", type),
                optionalString(obj, "role", type));
    }

    private static RegisterRequestDTO decodeRegisterRequest(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new RegisterRequestDTO(
                optionalString(obj, "username", type),
                optionalString(obj, "email", type),
                optionalString(obj, "password", type),
                optionalString(obj, "role", type));
    }

    private static RegisterResultDTO decodeRegisterResult(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new RegisterResultDTO(
                requireBoolean(obj, "success", type),
                optionalString(obj, "message", type));
    }

    private static ArrayList<UserSummaryDTO> decodeUserList(Object raw, String type) {
        List<Object> list = requirePayloadList(raw, type);
        ArrayList<UserSummaryDTO> users = new ArrayList<>(list.size());
        for (Object item : list) {
            Map<String, Object> obj = requirePayloadObject(item, type);
            users.add(new UserSummaryDTO(
                    optionalString(obj, "userId", type),
                    optionalString(obj, "username", type),
                    optionalString(obj, "email", type),
                    optionalString(obj, "role", type),
                    requireBoolean(obj, "active", type)));
        }
        return users;
    }

    // Giải mã payload AUCTION_LIST: chấp nhận cả tín hiệu chuỗi ("REQUEST"/"REFRESH") và mảng AuctionDTO.
    private static Object decodeAuctionList(Object raw, String type) {
        if (raw instanceof String signal) {
            return signal;
        }
        List<Object> list = requirePayloadList(raw, type);
        ArrayList<AuctionDTO> auctions = new ArrayList<>(list.size());
        for (Object item : list) {
            auctions.add(decodeAuctionDto(item, type));
        }
        return auctions;
    }

    private static AuctionDTO decodeAuctionDto(Object raw, String context) {
        Map<String, Object> obj = requirePayloadObject(raw, context);
        Integer bidCount = optionalInteger(obj, "bidCount", context);
        return new AuctionDTO(
                optionalString(obj, "auctionId", context),
                optionalString(obj, "productName", context),
                requireDouble(obj, "currentPrice", context),
                optionalStatus(obj, "status", context),
                optionalInstant(obj, "endsAt", context),
                optionalString(obj, "winnerBidderId", context),
                bidCount == null ? 0 : bidCount,
                optionalString(obj, "winnerUsername", context));
    }

    private static AuctionDetailDTO decodeAuctionDetail(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        AuctionDTO auction = obj.get("auction") == null ? null : decodeAuctionDto(obj.get("auction"), type);
        ProductDetailDTO product = obj.get("product") == null
                ? null : decodeProductDetail(obj.get("product"), type);
        String sellerUsername = optionalString(obj, "sellerUsername", type);
        List<BidDTO> bids = new ArrayList<>();
        Object rawBids = obj.get("bids");
        if (rawBids != null) {
            for (Object item : requirePayloadList(rawBids, type)) {
                bids.add(decodeBid(item, type));
            }
        }
        return new AuctionDetailDTO(auction, product, sellerUsername, bids);
    }

    private static BidRequestDTO decodeBidRequest(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new BidRequestDTO(
                optionalString(obj, "auctionId", type),
                optionalString(obj, "bidderId", type),
                requireDouble(obj, "amount", type));
    }

    private static BidDTO decodeBid(Object raw, String context) {
        Map<String, Object> obj = requirePayloadObject(raw, context);
        return new BidDTO(
                optionalString(obj, "bidId", context),
                optionalString(obj, "auctionId", context),
                optionalString(obj, "bidderId", context),
                requireDouble(obj, "amount", context),
                optionalInstant(obj, "bidTime", context),
                optionalString(obj, "bidderUsername", context));
    }

    private static AuctionEndDTO decodeAuctionEnd(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new AuctionEndDTO(
                optionalString(obj, "auctionId", type),
                optionalString(obj, "winnerBidderId", type),
                requireDouble(obj, "finalPrice", type),
                optionalInstant(obj, "endedAt", type),
                optionalString(obj, "winnerUsername", type));
    }

    private static ArrayList<ProductDetailDTO> decodeProductList(Object raw, String type) {
        List<Object> list = requirePayloadList(raw, type);
        ArrayList<ProductDetailDTO> products = new ArrayList<>(list.size());
        for (Object item : list) {
            products.add(decodeProductDetail(item, type));
        }
        return products;
    }

    private static ProductDetailDTO decodeProductDetail(Object raw, String context) {
        Map<String, Object> obj = requirePayloadObject(raw, context);
        return new ProductDetailDTO(
                optionalString(obj, "productId", context),
                optionalString(obj, "sellerId", context),
                optionalString(obj, "type", context),
                optionalString(obj, "name", context),
                requireDouble(obj, "startingPrice", context),
                optionalString(obj, "artist", context),
                optionalString(obj, "origin", context),
                optionalInteger(obj, "manufacturingYear", context),
                optionalString(obj, "auctionStatus", context));
    }

    private static ProductInputDTO decodeProductInput(Object raw, String context) {
        Map<String, Object> obj = requirePayloadObject(raw, context);
        return new ProductInputDTO(
                optionalString(obj, "type", context),
                optionalString(obj, "name", context),
                requireDouble(obj, "startingPrice", context),
                optionalString(obj, "artist", context),
                optionalString(obj, "origin", context),
                optionalInteger(obj, "manufacturingYear", context));
    }

    private static ProductUpdateDTO decodeProductUpdate(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        ProductInputDTO product = obj.get("product") == null
                ? null : decodeProductInput(obj.get("product"), type);
        return new ProductUpdateDTO(optionalString(obj, "productId", type), product);
    }

    private static ProductResultDTO decodeProductResult(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new ProductResultDTO(
                optionalString(obj, "productId", type),
                requireBoolean(obj, "success", type),
                optionalString(obj, "message", type));
    }

    private static CreateAuctionRequestDTO decodeCreateAuctionRequest(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new CreateAuctionRequestDTO(
                optionalString(obj, "productId", type),
                requireLong(obj, "durationMinutes", type));
    }

    private static PaymentRequestDTO decodePaymentRequest(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new PaymentRequestDTO(optionalString(obj, "auctionId", type));
    }

    private static PaymentResultDTO decodePaymentResult(Object raw, String type) {
        Map<String, Object> obj = requirePayloadObject(raw, type);
        return new PaymentResultDTO(
                optionalString(obj, "auctionId", type),
                requireBoolean(obj, "success", type),
                optionalString(obj, "message", type));
    }

    // Tạo LinkedHashMap từ các cặp (key, value) liên tiếp, giữ nguyên thứ tự trường khi xuất JSON.
    private static Map<String, Object> mapOf(Object... entries) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], entries[i + 1]);
        }
        return map;
    }

    // Các hàm tiện ích kiểm tra và trích xuất từng kiểu dữ liệu JSON an toàn khi giải mã DTO.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireObject(Object value, String context) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalArgumentException(context + " phải là JSON object.");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> requirePayloadObject(Object value, String type) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalArgumentException("Payload " + type + " không hợp lệ: cần JSON object.");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> requirePayloadList(Object value, String type) {
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        throw new IllegalArgumentException("Payload " + type + " không hợp lệ: cần JSON array.");
    }

    private static String requireString(Object value, String type) {
        if (value instanceof String str) {
            return str;
        }
        throw new IllegalArgumentException("Payload " + type + " không hợp lệ: cần chuỗi JSON.");
    }

    private static String requireNonBlankString(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value instanceof String str && !str.isBlank()) {
            return str;
        }
        throw new IllegalArgumentException(context + " thiếu hoặc sai trường '" + key + "'.");
    }

    private static String optionalString(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            return str;
        }
        throw new IllegalArgumentException(
                "Payload " + context + " sai kiểu chuỗi ở trường '" + key + "'.");
    }

    private static boolean requireBoolean(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw new IllegalArgumentException(
                "Payload " + context + " thiếu hoặc sai kiểu boolean ở trường '" + key + "'.");
    }

    private static double requireDouble(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value instanceof BigDecimal decimal) {
            double result = decimal.doubleValue();
            if (Double.isFinite(result)) {
                return result;
            }
        }
        throw new IllegalArgumentException(
                "Payload " + context + " thiếu hoặc sai kiểu số thực ở trường '" + key + "'.");
    }

    private static long requireLong(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value instanceof BigDecimal decimal) {
            try {
                return decimal.longValueExact();
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Payload " + context + " sai kiểu số nguyên ở trường '" + key + "'.", exception);
            }
        }
        throw new IllegalArgumentException(
                "Payload " + context + " thiếu hoặc sai kiểu số nguyên ở trường '" + key + "'.");
    }

    private static Integer optionalInteger(Map<String, Object> obj, String key, String context) {
        Object value = obj.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            try {
                return decimal.intValueExact();
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        "Payload " + context + " sai kiểu số nguyên ở trường '" + key + "'.", exception);
            }
        }
        throw new IllegalArgumentException(
                "Payload " + context + " sai kiểu số nguyên ở trường '" + key + "'.");
    }

    private static Instant optionalInstant(Map<String, Object> obj, String key, String context) {
        String raw = optionalString(obj, key, context);
        if (raw == null) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException(
                    "Payload " + context + " sai định dạng thời điểm ISO-8601 ở trường '" + key + "'.",
                    exception);
        }
    }

    private static AuctionStatus optionalStatus(Map<String, Object> obj, String key, String context) {
        String raw = optionalString(obj, key, context);
        if (raw == null) {
            return null;
        }
        try {
            return AuctionStatus.valueOf(raw);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Payload " + context + " sai trạng thái phiên '" + raw + "'.", exception);
        }
    }
}
