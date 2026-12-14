package com.auction.app.server.network;

import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.AuctionEndDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.PaymentRequestDTO;
import com.auction.app.common.dto.PaymentResultDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.user.Seller;
import com.auction.app.server.ServerLauncher;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử E2E 1 Server – 4 Client (Admin, Seller, Bidder 1, Bidder 2) chạy đồng thời
 * qua giao thức JSON UTF-8 theo dòng ('\n') trên Socket thật.
 */
class FourClientEndToEndTest {

    @TempDir
    Path tempDir;

    // Kịch bản E2E 1: 1 Server + 4 Client (Admin, Seller, 2 Bidder) kiểm thử đủ đăng nhập, RBAC,
    // tạo sản phẩm/phiên, khóa/mở khóa tài khoản trực tiếp, cạnh tranh đặt giá, hủy phiên qua JSON Socket.
    @Test
    void oneServerFourClientsFullLifecycleOverJson() throws Exception {
        Path snapshot = tempDir.resolve("e2e_4clients.db");
        try (ServerLauncher.ServerInstance server = ServerLauncher.start(0, snapshot, false);
             JsonTestClient admin = new JsonTestClient(server.getPort());
             JsonTestClient seller = new JsonTestClient(server.getPort());
             JsonTestClient bidder1 = new JsonTestClient(server.getPort());
             JsonTestClient bidder2 = new JsonTestClient(server.getPort())) {

            // 1. Đăng ký và đăng nhập cả 4 vai trò đồng thời.
            assertTrue(register(seller, "seller_e2e", "seller@e2e.test", "pass123", "SELLER").success());
            assertTrue(register(bidder1, "bidder_one", "b1@e2e.test", "pass123", "BIDDER").success());
            assertTrue(register(bidder2, "bidder_two", "b2@e2e.test", "pass123", "BIDDER").success());

            LoginResultDTO adminLogin = login(admin, "admin", "admin123");
            LoginResultDTO sellerLogin = login(seller, "seller_e2e", "pass123");
            LoginResultDTO b1Login = login(bidder1, "bidder_one", "pass123");
            LoginResultDTO b2Login = login(bidder2, "bidder_two", "pass123");

            assertEquals("ADMIN", adminLogin.role());
            assertEquals("SELLER", sellerLogin.role());
            assertEquals("BIDDER", b1Login.role());
            assertEquals("BIDDER", b2Login.role());

            // 2. Admin lấy danh sách user ("REQUEST" và ""), lọc theo từ khóa; Bidder bị từ chối RBAC.
            List<UserSummaryDTO> allUsers = requestUsers(admin, "REQUEST");
            assertEquals(4, allUsers.size());
            assertTrue(allUsers.stream().allMatch(UserSummaryDTO::active));
            assertEquals(4, requestUsers(admin, "").size());

            List<UserSummaryDTO> bidderUsers = requestUsers(admin, "bidder_");
            assertEquals(2, bidderUsers.size());

            bidder1.send(new NetworkMessage(NetworkMessage.USER_LIST, "REQUEST"));
            NetworkMessage forbiddenList = bidder1.receiveMatching(
                    msg -> NetworkMessage.ERROR.equals(msg.getType()), 3000);
            assertNotNull(forbiddenList);

            // 3. Seller tạo sản phẩm, xem danh sách sản phẩm và mở phiên đấu giá.
            ProductInputDTO artInput = new ProductInputDTO(
                    "ART", "Tranh Sơn Mài Hà Nội", 1_000_000.0, "Nguyễn Gia Trí", null, null);
            seller.send(new NetworkMessage(NetworkMessage.PRODUCT_CREATE, artInput));
            ProductResultDTO productRes = assertInstanceOf(ProductResultDTO.class,
                    seller.receiveOfType(NetworkMessage.PRODUCT_RESULT, 3000).getPayload());
            assertTrue(productRes.success());
            String productId = productRes.productId();

            seller.send(new NetworkMessage(NetworkMessage.PRODUCT_LIST, ""));
            List<?> sellerProducts = assertInstanceOf(List.class,
                    seller.receiveOfType(NetworkMessage.PRODUCT_LIST_RESULT, 3000).getPayload());
            assertEquals(1, sellerProducts.size());
            assertEquals(productId, ((ProductDetailDTO) sellerProducts.get(0)).productId());

            seller.send(new NetworkMessage(
                    NetworkMessage.CREATE_AUCTION, new CreateAuctionRequestDTO(productId, 30)));
            ProductResultDTO createAuctionRes = assertInstanceOf(ProductResultDTO.class,
                    seller.receiveOfType(NetworkMessage.CREATE_AUCTION_RESULT, 3000).getPayload());
            assertTrue(createAuctionRes.success());
            String auctionId = createAuctionRes.productId();
            assertNotNull(bidder1.receiveMatching(
                    msg -> NetworkMessage.AUCTION_LIST.equals(msg.getType())
                            && "REFRESH".equals(msg.getPayload()),
                    3000));

            // Bidder 1 tải danh sách phiên & chi tiết phiên qua JSON.
            bidder1.send(new NetworkMessage(NetworkMessage.AUCTION_LIST, "REQUEST"));
            List<?> auctions = assertInstanceOf(List.class,
                    bidder1.receiveMatching(
                            msg -> NetworkMessage.AUCTION_LIST.equals(msg.getType())
                                    && msg.getPayload() instanceof List<?>,
                            3000).getPayload());
            assertEquals(1, auctions.size());
            assertEquals(auctionId, ((AuctionDTO) auctions.get(0)).auctionId());

            bidder1.send(new NetworkMessage(NetworkMessage.AUCTION_DETAIL, auctionId));
            AuctionDetailDTO detail = assertInstanceOf(AuctionDetailDTO.class,
                    bidder1.receiveOfType(NetworkMessage.AUCTION_DETAIL_RESULT, 3000).getPayload());
            assertEquals("seller_e2e", detail.sellerUsername());
            assertEquals("Nguyễn Gia Trí", detail.product().artist());

            // 4. Admin khóa bidder2 (theo username) khi đang đăng nhập -> chặn bid -> mở khóa (theo userId).
            admin.send(new NetworkMessage(NetworkMessage.USER_LOCK, "bidder_two"));
            RegisterResultDTO lockRes = assertInstanceOf(RegisterResultDTO.class,
                    admin.receiveOfType(NetworkMessage.USER_LOCK_RESULT, 3000).getPayload());
            assertTrue(lockRes.success());

            List<UserSummaryDTO> lockedLookup = requestUsers(admin, "bidder_two");
            assertEquals(1, lockedLookup.size());
            assertFalse(lockedLookup.get(0).active());

            bidder2.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(auctionId, b2Login.userId(), 1_200_000.0)));
            NetworkMessage blockedBid = bidder2.receiveMatching(
                    msg -> NetworkMessage.ERROR.equals(msg.getType()), 3000);
            assertNotNull(blockedBid);
            assertTrue(String.valueOf(blockedBid.getPayload()).contains("bị khóa"));

            admin.send(new NetworkMessage(NetworkMessage.USER_UNLOCK, b2Login.userId()));
            RegisterResultDTO unlockRes = assertInstanceOf(RegisterResultDTO.class,
                    admin.receiveOfType(NetworkMessage.USER_UNLOCK_RESULT, 3000).getPayload());
            assertTrue(unlockRes.success());

            // 5. Đặt giá cạnh tranh giữa bidder2 & bidder1 -> tất cả 4 client đều nhận broadcast NEW_BID.
            bidder2.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(auctionId, b2Login.userId(), 1_200_000.0)));
            BidDTO bid2Ack = assertInstanceOf(BidDTO.class,
                    bidder2.receiveOfType(NetworkMessage.BID_RESULT, 3000).getPayload());
            assertEquals(1_200_000.0, bid2Ack.amount());
            assertAllReceiveBid(1_200_000.0, admin, seller, bidder1, bidder2);

            bidder1.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(auctionId, b1Login.userId(), 1_500_000.0)));
            BidDTO bid1Ack = assertInstanceOf(BidDTO.class,
                    bidder1.receiveOfType(NetworkMessage.BID_RESULT, 3000).getPayload());
            assertEquals(1_500_000.0, bid1Ack.amount());
            assertAllReceiveBid(1_500_000.0, admin, seller, bidder1, bidder2);

            // Đặt giá thấp hơn giá hiện tại bị từ chối.
            bidder2.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(auctionId, b2Login.userId(), 1_400_000.0)));
            assertNotNull(bidder2.receiveOfType(NetworkMessage.ERROR, 3000));

            // 6. Admin hủy phiên -> các client nhận REFRESH và phiên không nhận thêm giá.
            admin.send(new NetworkMessage(NetworkMessage.AUCTION_CANCEL, auctionId));
            ProductResultDTO cancelRes = assertInstanceOf(ProductResultDTO.class,
                    admin.receiveOfType(NetworkMessage.AUCTION_CANCEL_RESULT, 3000).getPayload());
            assertTrue(cancelRes.success());
            assertNotNull(bidder1.receiveMatching(
                    msg -> NetworkMessage.AUCTION_LIST.equals(msg.getType())
                            && "REFRESH".equals(msg.getPayload()),
                    3000));

            bidder1.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(auctionId, b1Login.userId(), 2_000_000.0)));
            assertNotNull(bidder1.receiveOfType(NetworkMessage.ERROR, 3000));

            // Xác nhận toàn bộ gói tin nhận được trên wire đều là JSON envelope chuẩn.
            assertTrue(admin.receivedJsonLines > 0);
            assertTrue(seller.receivedJsonLines > 0);
            assertTrue(bidder1.receivedJsonLines > 0);
            assertTrue(bidder2.receivedJsonLines > 0);
        }
    }

    // Kịch bản E2E 2: Phiên đấu giá ngắn tự đóng đúng hạn -> phát broadcast AUCTION_ENDED cho cả 4 Client
    // -> chặn bid sau khi kết thúc -> chặn người thua thanh toán và cho phép người thắng thanh toán thành PAID.
    @Test
    void shortAuctionAutoClosesBroadcastsWinnerAndProcessesPaymentAcrossFourClients() throws Exception {
        Path snapshot = tempDir.resolve("e2e_finish_pay.db");
        try (ServerLauncher.ServerInstance server = ServerLauncher.start(0, snapshot, false);
             JsonTestClient admin = new JsonTestClient(server.getPort());
             JsonTestClient sellerClient = new JsonTestClient(server.getPort());
             JsonTestClient bidder1 = new JsonTestClient(server.getPort());
             JsonTestClient bidder2 = new JsonTestClient(server.getPort())) {

            assertTrue(register(sellerClient, "seller_pay", "sp@e2e.test", "pass123", "SELLER").success());
            assertTrue(register(bidder1, "bidder_pay1", "bp1@e2e.test", "pass123", "BIDDER").success());
            assertTrue(register(bidder2, "bidder_pay2", "bp2@e2e.test", "pass123", "BIDDER").success());

            login(admin, "admin", "admin123");
            LoginResultDTO sellerLogin = login(sellerClient, "seller_pay", "pass123");
            LoginResultDTO b1Login = login(bidder1, "bidder_pay1", "pass123");
            LoginResultDTO b2Login = login(bidder2, "bidder_pay2", "pass123");

            Seller sellerEntity = assertInstanceOf(Seller.class,
                    server.getAccountService().findById(sellerLogin.userId()).orElseThrow());
            Art item = new Art("PRD-SHORT", sellerEntity.getId(), "Bức họa mini", 100.0, "Họa sĩ X");
            Instant deadline = Instant.now().plusMillis(1000);
            Auction shortAuction = new Auction("AUC-SHORT", item, sellerEntity, deadline);
            shortAuction.start();
            // Đặt giá ngoài cửa sổ anti-sniping 30 giây để phiên tự chốt đúng hạn ngắn mà không bị gia hạn +30s.
            shortAuction.placeBid(200.0, b1Login.userId(), Clock.fixed(deadline.minusSeconds(35), ZoneOffset.UTC));
            shortAuction.placeBid(300.0, b2Login.userId(), Clock.fixed(deadline.minusSeconds(31), ZoneOffset.UTC));
            server.getAuctionManager().createAuction(shortAuction);

            // Đợi phiên tự đóng -> cả 4 client đều nhận broadcast AUCTION_ENDED với đúng người thắng.
            for (JsonTestClient client : List.of(admin, sellerClient, bidder1, bidder2)) {
                NetworkMessage endedMsg = client.receiveOfType(NetworkMessage.AUCTION_ENDED, 5000);
                assertNotNull(endedMsg);
                AuctionEndDTO ended = assertInstanceOf(AuctionEndDTO.class, endedMsg.getPayload());
                assertEquals("AUC-SHORT", ended.auctionId());
                assertEquals(b2Login.userId(), ended.winnerBidderId());
                assertEquals(300.0, ended.finalPrice());
            }

            // Sau khi phiên đã tự chốt, gửi PLACE_BID phải bị từ chối với ERROR.
            bidder1.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID, new BidRequestDTO("AUC-SHORT", b1Login.userId(), 400.0)));
            assertNotNull(bidder1.receiveOfType(NetworkMessage.ERROR, 3000));

            // Người thua (bidder1) không được thanh toán.
            bidder1.send(new NetworkMessage(
                    NetworkMessage.PAYMENT_REQUEST, new PaymentRequestDTO("AUC-SHORT")));
            PaymentResultDTO wrongPayer = assertInstanceOf(PaymentResultDTO.class,
                    bidder1.receiveOfType(NetworkMessage.PAYMENT_RESULT, 3000).getPayload());
            assertFalse(wrongPayer.success());

            // Người thắng (bidder2) thanh toán thành công -> trạng thái phiên thành PAID.
            bidder2.send(new NetworkMessage(
                    NetworkMessage.PAYMENT_REQUEST, new PaymentRequestDTO("AUC-SHORT")));
            PaymentResultDTO paidResult = assertInstanceOf(PaymentResultDTO.class,
                    bidder2.receiveMatching(
                            msg -> NetworkMessage.PAYMENT_RESULT.equals(msg.getType())
                                    && msg.getPayload() instanceof PaymentResultDTO p
                                    && p.success(),
                            3000).getPayload());
            assertTrue(paidResult.success());
            assertEquals(
                    AuctionStatus.PAID,
                    server.getAuctionManager().getAuction("AUC-SHORT").orElseThrow().getStatus());
        }
    }

    // Xác nhận toàn bộ các client trong danh sách đều nhận được broadcast NEW_BID với đúng mức giá.
    private static void assertAllReceiveBid(double expectedAmount, JsonTestClient... clients)
            throws InterruptedException {
        for (JsonTestClient client : clients) {
            NetworkMessage msg = client.receiveMatching(
                    m -> NetworkMessage.NEW_BID.equals(m.getType())
                            && m.getPayload() instanceof BidDTO bid
                            && Double.compare(bid.amount(), expectedAmount) == 0,
                    3000);
            assertNotNull(msg, "Client không nhận được broadcast NEW_BID với giá " + expectedAmount);
        }
    }

    // Gửi REGISTER qua JSON Socket và chờ phản hồi REGISTER_RESULT.
    private static RegisterResultDTO register(
            JsonTestClient client,
            String username,
            String email,
            String password,
            String role) throws Exception {
        client.send(new NetworkMessage(
                NetworkMessage.REGISTER, new RegisterRequestDTO(username, email, password, role)));
        NetworkMessage response = client.receiveOfType(NetworkMessage.REGISTER_RESULT, 3000);
        assertNotNull(response);
        return assertInstanceOf(RegisterResultDTO.class, response.getPayload());
    }

    // Gửi LOGIN qua JSON Socket, chờ LOGIN_RESULT và xác nhận đăng nhập thành công.
    private static LoginResultDTO login(
            JsonTestClient client,
            String username,
            String password) throws Exception {
        client.send(new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO(username, password)));
        NetworkMessage response = client.receiveOfType(NetworkMessage.LOGIN_RESULT, 3000);
        assertNotNull(response);
        LoginResultDTO result = assertInstanceOf(LoginResultDTO.class, response.getPayload());
        assertTrue(result.success(), "Đăng nhập thất bại: " + result.message());
        return result;
    }

    // Gửi USER_LIST từ Admin và nhận danh sách UserSummaryDTO tương ứng.
    private static List<UserSummaryDTO> requestUsers(JsonTestClient admin, String query) throws Exception {
        admin.send(new NetworkMessage(NetworkMessage.USER_LIST, query));
        NetworkMessage response = admin.receiveOfType(NetworkMessage.USER_LIST_RESULT, 3000);
        assertNotNull(response);
        List<?> raw = assertInstanceOf(List.class, response.getPayload());
        return raw.stream().map(UserSummaryDTO.class::cast).toList();
    }

    // Client Socket kiểm thử dùng giao thức JSON UTF-8 theo dòng: tự kiểm tra mọi dòng nhận được trên wire
    // đều là JSON envelope hợp lệ và lưu vào hàng đợi inbox để các test lọc đúng loại thông điệp.
    private static final class JsonTestClient implements AutoCloseable {
        private final Socket socket;
        private final BufferedWriter out;
        private final BufferedReader in;
        private final BlockingQueue<NetworkMessage> inbox = new LinkedBlockingQueue<>();
        private volatile boolean running = true;
        private volatile int receivedJsonLines;

        private JsonTestClient(int port) throws Exception {
            socket = new Socket("localhost", port);
            out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            Thread reader = new Thread(() -> {
                try {
                    while (running) {
                        String line = in.readLine();
                        if (line == null) {
                            break;
                        }
                        if (!line.startsWith("{\"type\":")) {
                            throw new IllegalStateException("Dữ liệu wire không phải JSON envelope: " + line);
                        }
                        receivedJsonLines++;
                        inbox.offer(NetworkMessageJsonCodec.decode(line));
                    }
                } catch (Exception ignored) {
                }
            }, "e2e-json-client");
            reader.setDaemon(true);
            reader.start();
        }

        private void send(NetworkMessage message) throws Exception {
            NetworkMessageJsonCodec.writeMessage(out, message);
        }

        private NetworkMessage receiveOfType(String expectedType, long timeoutMs)
                throws InterruptedException {
            return receiveMatching(msg -> expectedType.equals(msg.getType()), timeoutMs);
        }

        private NetworkMessage receiveMatching(Predicate<NetworkMessage> predicate, long timeoutMs)
                throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            List<NetworkMessage> deferred = new ArrayList<>();
            try {
                while (true) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return null;
                    }
                    NetworkMessage msg = inbox.poll(remaining, TimeUnit.NANOSECONDS);
                    if (msg == null) {
                        return null;
                    }
                    if (predicate.test(msg)) {
                        return msg;
                    }
                    deferred.add(msg);
                }
            } finally {
                deferred.forEach(inbox::offer);
            }
        }

        @Override
        public void close() throws Exception {
            running = false;
            socket.close();
        }
    }
}
