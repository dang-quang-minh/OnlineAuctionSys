package com.auction.app.server.network;

import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.user.Seller;
import com.auction.app.server.service.AccountService;
import com.auction.app.server.service.AuctionManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerNetworkMultiClientTest {

    private ServerNetwork serverNetwork;
    private AuctionManager auctionManager;
    private AccountService accountService;
    private int port;
    private String testAuctionId;

    @BeforeEach
    void setUp() throws Exception {
        accountService = new AccountService();
        auctionManager = AuctionManager.getInstance(); // Dùng getInstance()
        AccountHandler accountHandler = new AccountHandler(accountService);
        ProductCatalogHandler productCatalogHandler = new ProductCatalogHandler();

        // Khởi động server với cổng ngẫu nhiên (port 0)
        serverNetwork = new ServerNetwork(0, auctionManager, accountHandler, productCatalogHandler, accountService);
        serverNetwork.start();
        port = serverNetwork.getPort();

        // Đăng ký tài khoản mẫu dùng RegisterRequestDTO
        accountService.register(new RegisterRequestDTO("bidder1", "bidder1@test.com", "pass123", "BIDDER"));
        accountService.register(new RegisterRequestDTO("bidder2", "bidder2@test.com", "pass123", "BIDDER"));
        accountService.register(new RegisterRequestDTO("seller1", "seller1@test.com", "pass123", "SELLER"));

        // Tạo phiên đấu giá mẫu (dùng ID riêng tránh trùng các test khác)
        Seller seller = new Seller("S1", "seller1", "pass", "seller@test.com");
        Art product = new Art("P1", "S1", "Bức tranh mùa thu", 100.0, "Họa sĩ A");
        testAuctionId = "AUC-" + UUID.randomUUID();
        Auction auction = new Auction(testAuctionId, product, seller, Instant.now().plusSeconds(300));
        auction.start();
        auctionManager.createAuction(auction);
    }

    @AfterEach
    void tearDown() {
        if (serverNetwork != null) {
            serverNetwork.close();
        }
        // Không đóng auctionManager.getInstance() để tránh ảnh hưởng test khác
    }

    // Client kiểm thử giao tiếp qua JSON UTF-8 theo dòng (thay thế ObjectInputStream/ObjectOutputStream).
    static class TestClient implements AutoCloseable {
        final Socket socket;
        final BufferedWriter out;
        final BufferedReader in;
        final BlockingQueue<NetworkMessage> inbox = new LinkedBlockingQueue<>();
        volatile boolean running = true;

        TestClient(int port) throws Exception {
            socket = new Socket("localhost", port);
            out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            Thread reader = new Thread(() -> {
                try {
                    while (running) {
                        NetworkMessage msg = NetworkMessageJsonCodec.readMessage(in);
                        if (msg == null) {
                            break;
                        }
                        inbox.offer(msg);
                    }
                } catch (Exception ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();
        }

        void send(NetworkMessage msg) throws Exception {
            NetworkMessageJsonCodec.writeMessage(out, msg);
        }

        NetworkMessage receive(long timeoutMs) throws InterruptedException {
            return inbox.poll(timeoutMs, TimeUnit.MILLISECONDS);
        }

        @Override
        public void close() throws Exception {
            running = false;
            socket.close();
        }
    }

    @Test
    void unauthenticatedBidIsRejected() throws Exception {
        try (TestClient client = new TestClient(port)) {
            client.send(new NetworkMessage(NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, "any-id", 150.0)));
            NetworkMessage res = client.receive(3000);
            assertNotNull(res);
            assertEquals(NetworkMessage.ERROR, res.getType());
        }
    }

    @Test
    void sellerAndAdminCannotPlaceBids() throws Exception {
        try (TestClient seller = new TestClient(port);
             TestClient admin = new TestClient(port)) {
            login(seller, "seller1", "pass123");
            login(admin, "admin", "admin123");

            seller.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, "SEL-1001", 150.0)));
            admin.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, "admin-001", 150.0)));

            assertEquals(NetworkMessage.ERROR, seller.receive(3000).getType());
            assertEquals(NetworkMessage.ERROR, admin.receive(3000).getType());
        }
    }

    @Test
    void bidderCannotLockUsersOrCancelAuctions() throws Exception {
        try (TestClient client = new TestClient(port)) {
            login(client, "bidder1", "pass123");

            client.send(new NetworkMessage(NetworkMessage.USER_LOCK, "bidder2"));
            assertEquals(NetworkMessage.ERROR, client.receive(3000).getType());

            client.send(new NetworkMessage(NetworkMessage.AUCTION_CANCEL, testAuctionId));
            assertEquals(NetworkMessage.ERROR, client.receive(3000).getType());
        }
    }

    @Test
    void bidderCannotImpersonateAnotherBidderOrSendWrongPayloadType() throws Exception {
        String otherBidderId = accountService.findByUsername("bidder2").orElseThrow().getId();
        try (TestClient client = new TestClient(port)) {
            login(client, "bidder1", "pass123");

            client.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, otherBidderId, 150.0)));
            NetworkMessage spoofedBidResult = client.receive(3000);
            assertEquals(NetworkMessage.ERROR, spoofedBidResult.getType());
            assertTrue(String.valueOf(spoofedBidResult.getPayload()).contains("người dùng khác"));

            client.send(new NetworkMessage(NetworkMessage.PLACE_BID, "not-a-bid-request"));
            NetworkMessage invalidPayloadResult = client.receive(3000);
            assertEquals(NetworkMessage.ERROR, invalidPayloadResult.getType());
            assertTrue(String.valueOf(invalidPayloadResult.getPayload()).contains("Payload PLACE_BID"));
        }
    }

    @Test
    void failedLoginClearsAuthenticatedSocketSession() throws Exception {
        String bidderId = accountService.findByUsername("bidder1").orElseThrow().getId();
        try (TestClient client = new TestClient(port)) {
            login(client, "bidder1", "pass123");

            client.send(new NetworkMessage(
                    NetworkMessage.LOGIN, new LoginDTO("bidder1", "wrong-password")));
            NetworkMessage failedLogin = client.receive(3000);
            assertEquals(NetworkMessage.LOGIN_RESULT, failedLogin.getType());
            assertTrue(!((LoginResultDTO) failedLogin.getPayload()).success());

            client.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, bidderId, 150.0)));
            NetworkMessage bidResult = client.receive(3000);
            assertEquals(NetworkMessage.ERROR, bidResult.getType());
            assertTrue(String.valueOf(bidResult.getPayload()).contains("cần đăng nhập"));
        }
    }

    @Test
    void loggedInBidderCannotBidWhileLockedAndCanBidAfterUnlock() throws Exception {
        try (TestClient bidder = new TestClient(port);
             TestClient admin = new TestClient(port)) {
            String bidderId = login(bidder, "bidder1", "pass123").userId();
            login(admin, "admin", "admin123");
            NetworkMessage bid = new NetworkMessage(
                    NetworkMessage.PLACE_BID, new BidRequestDTO(testAuctionId, bidderId, 150));

            admin.send(new NetworkMessage(NetworkMessage.USER_LOCK, "bidder1"));
            assertEquals(NetworkMessage.USER_LOCK_RESULT, admin.receive(3000).getType());
            bidder.send(bid);
            NetworkMessage rejected = bidder.receive(3000);
            assertEquals(NetworkMessage.ERROR, rejected.getType());
            assertTrue(String.valueOf(rejected.getPayload()).contains("đã bị khóa"));
            assertTrue(auctionManager.getAuction(testAuctionId).orElseThrow().getBidHistory().isEmpty());

            admin.send(new NetworkMessage(NetworkMessage.USER_UNLOCK, "bidder1"));
            assertEquals(NetworkMessage.USER_UNLOCK_RESULT, admin.receive(3000).getType());
            bidder.send(bid);
            assertEquals(NetworkMessage.NEW_BID, bidder.receive(3000).getType());
            assertEquals(NetworkMessage.BID_RESULT, bidder.receive(3000).getType());
        }
    }

    @Test
    void watchingClientReceivesRefreshAndCanReadTheExtendedDeadline() throws Exception {
        Instant originalDeadline = Instant.now().plusSeconds(20);
        Seller seller = new Seller("S1", "seller1", "pass", "seller@test.com");
        Art product = new Art("P2", seller.getId(), "Art", 100, "Artist");
        String auctionId = "AUC-" + UUID.randomUUID();
        Auction auction = new Auction(auctionId, product, seller, originalDeadline);
        auction.start();
        auctionManager.createAuction(auction);

        try (TestClient bidder = new TestClient(port);
             TestClient viewer = new TestClient(port)) {
            String bidderId = login(bidder, "bidder1", "pass123").userId();
            login(viewer, "bidder2", "pass123");
            bidder.send(new NetworkMessage(
                    NetworkMessage.PLACE_BID, new BidRequestDTO(auctionId, bidderId, 150)));

            NetworkMessage newBid = viewer.receive(3000);
            assertEquals(NetworkMessage.NEW_BID, newBid.getType());
            NetworkMessage refresh = viewer.receive(3000);
            assertEquals(NetworkMessage.AUCTION_LIST, refresh.getType());
            assertEquals("REFRESH", refresh.getPayload());

            viewer.send(new NetworkMessage(NetworkMessage.AUCTION_DETAIL, auctionId));
            NetworkMessage detail = viewer.receive(3000);
            assertEquals(NetworkMessage.AUCTION_DETAIL_RESULT, detail.getType());
            AuctionDetailDTO payload = (AuctionDetailDTO) detail.getPayload();
            assertEquals(originalDeadline.plusSeconds(30), payload.auction().endsAt());
            assertEquals(List.of(newBid.getPayload()), payload.bids());
        }
    }

    @Test
    void multiClientsReceiveBroadcastAndOneDisconnectDoesNotCrashServer() throws Exception {
        try (TestClient client1 = new TestClient(port);
             TestClient client2 = new TestClient(port)) {

            // 1. Client 1 Đăng nhập
            client1.send(new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO("bidder1", "pass123")));
            NetworkMessage loginRes1 = client1.receive(3000);
            assertNotNull(loginRes1);
            assertEquals(NetworkMessage.LOGIN_RESULT, loginRes1.getType());
            String bidder1Id = ((LoginResultDTO) loginRes1.getPayload()).userId();

            // 2. Client 2 Đăng nhập
            client2.send(new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO("bidder2", "pass123")));
            NetworkMessage loginRes2 = client2.receive(3000);
            assertNotNull(loginRes2);
            assertEquals(NetworkMessage.LOGIN_RESULT, loginRes2.getType());
            String bidder2Id = ((LoginResultDTO) loginRes2.getPayload()).userId();

            // 3. Client 1 đặt giá 150.0
            client1.send(new NetworkMessage(NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, bidder1Id, 150.0)));

            // Client 1 nhận 2 messages: NEW_BID và BID_RESULT
            NetworkMessage c1MsgA = client1.receive(3000);
            NetworkMessage c1MsgB = client1.receive(3000);
            assertNotNull(c1MsgA);
            assertNotNull(c1MsgB);
            Set<String> c1Types = Set.of(c1MsgA.getType(), c1MsgB.getType());
            assertTrue(c1Types.contains(NetworkMessage.BID_RESULT));
            assertTrue(c1Types.contains(NetworkMessage.NEW_BID));

            // Client 2 nhận được broadcast NEW_BID
            NetworkMessage broadcastForClient2 = client2.receive(3000);
            assertNotNull(broadcastForClient2);
            assertEquals(NetworkMessage.NEW_BID, broadcastForClient2.getType());
            assertEquals(150.0, ((BidDTO) broadcastForClient2.getPayload()).amount());

            // 4. Client 1 ngắt kết nối đột ngột
            client1.close();

            // 5. Client 2 tiếp tục đặt giá 200.0 -> Server vẫn hoạt động bình thường
            client2.send(new NetworkMessage(NetworkMessage.PLACE_BID,
                    new BidRequestDTO(testAuctionId, bidder2Id, 200.0)));

            // Client 2 nhận 2 messages cho lượt bid của mình
            NetworkMessage c2MsgA = client2.receive(3000);
            NetworkMessage c2MsgB = client2.receive(3000);
            assertNotNull(c2MsgA);
            assertNotNull(c2MsgB);

            Set<String> client2Types = Set.of(c2MsgA.getType(), c2MsgB.getType());
            assertTrue(client2Types.contains(NetworkMessage.BID_RESULT));
            assertTrue(client2Types.contains(NetworkMessage.NEW_BID));
        }
    }

    private static LoginResultDTO login(
            TestClient client,
            String username,
            String password) throws Exception {
        client.send(new NetworkMessage(
                NetworkMessage.LOGIN, new LoginDTO(username, password)));
        NetworkMessage response = client.receive(3000);
        assertNotNull(response);
        assertEquals(NetworkMessage.LOGIN_RESULT, response.getType());
        LoginResultDTO result = (LoginResultDTO) response.getPayload();
        assertTrue(result.success());
        return result;
    }
}