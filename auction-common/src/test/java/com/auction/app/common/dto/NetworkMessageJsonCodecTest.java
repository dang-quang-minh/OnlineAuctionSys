package com.auction.app.common.dto;

import com.auction.app.common.model.AuctionStatus;
import java.io.BufferedReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử đơn vị cho bộ mã hóa/giải mã JSON UTF-8 theo dòng ({@link NetworkMessageJsonCodec}).
 * Đảm bảo toàn bộ DTO của hệ thống chuyển đổi hai chiều (round-trip) chính xác và từ chối JSON lỗi.
 */
class NetworkMessageJsonCodecTest {

    // Kiểm tra mã hóa/giải mã hai chiều cho toàn bộ gói tin tài khoản và quản trị (LOGIN, REGISTER, USER_*).
    @Test
    void roundTripsAllAccountAndAdminMessages() {
        assertRoundTrip(new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO("admin", "admin123")));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.LOGIN_RESULT,
                new LoginResultDTO(true, "Đăng nhập thành công.", "admin-001", "ADMIN")));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.LOGIN_RESULT,
                new LoginResultDTO(false, "Sai mật khẩu.", null, null)));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.REGISTER,
                new RegisterRequestDTO("bidder_1", "bidder@example.com", "secret1", "BIDDER")));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.REGISTER_RESULT,
                new RegisterResultDTO(true, "Đăng ký thành công.")));
        assertRoundTrip(new NetworkMessage(NetworkMessage.USER_LIST, "REQUEST"));

        ArrayList<UserSummaryDTO> users = new ArrayList<>(List.of(
                new UserSummaryDTO("admin-001", "admin", "admin@auction.com", "ADMIN", true),
                new UserSummaryDTO("BID-1001", "minh", "minh@test.com", "BIDDER", false)));
        assertRoundTrip(new NetworkMessage(NetworkMessage.USER_LIST_RESULT, users));

        assertRoundTrip(new NetworkMessage(NetworkMessage.USER_LOCK, "minh"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.USER_LOCK_RESULT, new RegisterResultDTO(true, "Đã khóa")));
        assertRoundTrip(new NetworkMessage(NetworkMessage.USER_UNLOCK, "minh"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.USER_UNLOCK_RESULT, new RegisterResultDTO(true, "Đã mở khóa")));
    }

    // Kiểm tra mã hóa/giải mã hai chiều cho toàn bộ gói tin đấu giá, đặt giá, sản phẩm, thanh toán và lỗi.
    @Test
    void roundTripsAllAuctionBidProductAndPaymentMessages() {
        Instant endsAt = Instant.parse("2026-12-15T10:30:45.123Z");
        Instant bidTime = Instant.parse("2026-12-15T09:15:00Z");

        AuctionDTO auction = new AuctionDTO(
                "AUC-001", "Tranh \"Mùa Thu\" \\ Việt Nam", 1_500_000.5,
                AuctionStatus.RUNNING, endsAt, "BID-1001", 5, "bidder_one");
        ProductDetailDTO product = new ProductDetailDTO(
                "PRD-1", "SEL-1", "VEHICLE", "Xe cổ\n1968", 500_000.0, null, null, 1968);
        BidDTO bid = new BidDTO("BID-99", "AUC-001", "BID-1001", 1_500_000.5, bidTime, "bidder_one");
        assertEquals("bidder_one", auction.displayWinner());
        assertEquals("bidder_one", bid.displayBidder());

        assertRoundTrip(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REQUEST"));
        assertRoundTrip(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.AUCTION_LIST, new ArrayList<>(List.of(auction))));

        assertRoundTrip(new NetworkMessage(NetworkMessage.AUCTION_DETAIL, "AUC-001"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.AUCTION_DETAIL_RESULT,
                new AuctionDetailDTO(auction, product, "seller_a", List.of(bid))));

        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PLACE_BID, new BidRequestDTO("AUC-001", "BID-1001", 200.0)));
        assertRoundTrip(new NetworkMessage(NetworkMessage.BID_RESULT, bid));
        assertRoundTrip(new NetworkMessage(NetworkMessage.NEW_BID, bid));
        assertRoundTrip(new NetworkMessage(NetworkMessage.NEW_BID, "test-event"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.AUCTION_ENDED,
                new AuctionEndDTO("AUC-001", "BID-1001", 1_500_000.5, endsAt, "bidder_one")));
        assertEquals("bidder_one",
                new AuctionEndDTO("AUC-001", "BID-1001", 1_500_000.5, endsAt, "bidder_one").displayWinner());
        assertEquals("BID-1001",
                new AuctionEndDTO("AUC-001", "BID-1001", 1_500_000.5, endsAt).displayWinner());

        assertRoundTrip(new NetworkMessage(NetworkMessage.PRODUCT_LIST, ""));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PRODUCT_LIST_RESULT, new ArrayList<>(List.of(product))));
        ProductInputDTO input = new ProductInputDTO(
                "ARTIFACT", "Bình gốm\tChu Đậu", 300_000.0, null, "Hải Dương", null);
        assertRoundTrip(new NetworkMessage(NetworkMessage.PRODUCT_CREATE, input));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PRODUCT_UPDATE, new ProductUpdateDTO("PRD-1", input)));
        assertRoundTrip(new NetworkMessage(NetworkMessage.PRODUCT_DELETE, "PRD-1"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PRODUCT_RESULT, new ProductResultDTO("PRD-1", true, "OK")));

        assertRoundTrip(new NetworkMessage(
                NetworkMessage.CREATE_AUCTION, new CreateAuctionRequestDTO("PRD-1", 45L)));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.CREATE_AUCTION_RESULT,
                new ProductResultDTO("AUC-001", true, "Đã mở phiên")));
        assertRoundTrip(new NetworkMessage(NetworkMessage.AUCTION_CANCEL, "AUC-001"));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.AUCTION_CANCEL_RESULT,
                new ProductResultDTO("AUC-001", true, "Đã hủy")));

        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PAYMENT_REQUEST, new PaymentRequestDTO("AUC-001")));
        assertRoundTrip(new NetworkMessage(
                NetworkMessage.PAYMENT_RESULT,
                new PaymentResultDTO("AUC-001", true, "Thanh toán thành công")));
        assertRoundTrip(new NetworkMessage(NetworkMessage.ERROR, "Yêu cầu bị từ chối."));
        assertRoundTrip(new NetworkMessage("PING", "from-client"));
    }

    // Kiểm tra đúng cấu trúc envelope {"type":...,"payload":...}, Instant chuẩn ISO-8601 và không xuống dòng thô.
    @Test
    void encodesExactEnvelopeFormatWithIsoInstantAndSingleLine() {
        NetworkMessage bidRequest = new NetworkMessage(
                NetworkMessage.PLACE_BID, new BidRequestDTO("A1", "U1", 200.0));
        String json = NetworkMessageJsonCodec.encode(bidRequest);
        assertEquals(
                "{\"type\":\"PLACE_BID\",\"payload\":{\"auctionId\":\"A1\",\"bidderId\":\"U1\",\"amount\":200.0}}",
                json);
        assertFalse(json.contains("\n"));
        assertFalse(json.contains("\r"));

        NetworkMessage newlinePayload = new NetworkMessage(NetworkMessage.ERROR, "Dòng 1\nDòng 2\r\t\"trích\"");
        String escaped = NetworkMessageJsonCodec.encode(newlinePayload);
        assertFalse(escaped.contains("\n"));
        assertFalse(escaped.contains("\r"));
        assertEquals(newlinePayload.getPayload(), NetworkMessageJsonCodec.decode(escaped).getPayload());

        Instant timestamp = Instant.parse("2026-12-13T16:45:00Z");
        String bidJson = NetworkMessageJsonCodec.encode(new NetworkMessage(
                NetworkMessage.NEW_BID, new BidDTO("B1", "A1", "U1", 250.0, timestamp)));
        assertTrue(bidJson.contains("\"bidTime\":\"2026-12-13T16:45:00Z\""));
    }

    // Kiểm tra ghi/đọc nhiều thông điệp liên tiếp ngăn cách bằng '\n' cho tới khi gặp EOF (trả về null).
    @Test
    void writesAndReadsNewlineDelimitedStreamUntilEof() throws Exception {
        StringWriter writer = new StringWriter();
        NetworkMessage first = new NetworkMessage(NetworkMessage.AUCTION_LIST, "REQUEST");
        NetworkMessage second = new NetworkMessage(NetworkMessage.AUCTION_LIST, "REFRESH");

        NetworkMessageJsonCodec.writeMessage(writer, first);
        NetworkMessageJsonCodec.writeMessage(writer, second);

        String wire = writer.toString();
        assertEquals(2, wire.split("\n", -1).length - 1);

        BufferedReader reader = new BufferedReader(new StringReader(wire));
        NetworkMessage decodedFirst = NetworkMessageJsonCodec.readMessage(reader);
        NetworkMessage decodedSecond = NetworkMessageJsonCodec.readMessage(reader);
        NetworkMessage eof = NetworkMessageJsonCodec.readMessage(reader);

        assertEquals(first.getPayload(), decodedFirst.getPayload());
        assertEquals(second.getPayload(), decodedSecond.getPayload());
        assertNull(eof);
    }

    // Kiểm tra giải mã Unicode escape dạng 4 chữ số hex và ném IllegalArgumentException với JSON lỗi.
    @Test
    void decodesUnicodeEscapesAndRejectsMalformedJsonOrWrongPayloads() {
        String unicodeJson = "{\"type\":\"ERROR\",\"payload\":\"Xin ch\\u00e0o \\/ \\b\\f\\n\\r\\t\"}";
        NetworkMessage decoded = NetworkMessageJsonCodec.decode(unicodeJson);
        assertEquals("Xin chào / \b\f\n\r\t", decoded.getPayload());

        assertThrows(IllegalArgumentException.class, () -> NetworkMessageJsonCodec.decode(""));
        assertThrows(IllegalArgumentException.class, () -> NetworkMessageJsonCodec.decode("{invalid"));
        assertThrows(IllegalArgumentException.class, () -> NetworkMessageJsonCodec.decode("[]"));
        assertThrows(IllegalArgumentException.class, () -> NetworkMessageJsonCodec.decode("{\"type\":\"ERROR\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkMessageJsonCodec.decode("{\"type\":\"ERROR\",\"payload\":null}"));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkMessageJsonCodec.decode("{\"type\":\"PLACE_BID\",\"payload\":\"not-object\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkMessageJsonCodec.decode("{\"type\":\"ERROR\",\"payload\":123} trailing"));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkMessageJsonCodec.encode(
                        new NetworkMessage(NetworkMessage.PLACE_BID,
                                new BidRequestDTO("A1", "U1", Double.NaN))));
    }

    // Tiện ích kiểm chứng 1 gói tin sau khi encode ra đúng 1 dòng JSON rồi decode lại phải khớp nguyên vẹn.
    private static void assertRoundTrip(NetworkMessage original) {
        String json = NetworkMessageJsonCodec.encode(original);
        assertFalse(json.contains("\n"), "JSON không được chứa newline thô.");
        assertFalse(json.contains("\r"), "JSON không được chứa carriage return thô.");
        NetworkMessage decoded = NetworkMessageJsonCodec.decode(json);
        assertEquals(original.getType(), decoded.getType());
        assertEquals(original.getPayload(), decoded.getPayload());
    }
}
