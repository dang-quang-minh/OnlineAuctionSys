package com.auction.app.server;

import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.NetworkMessageJsonCodec;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.ProductUpdateDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.user.Seller;
import com.auction.app.server.repository.AuctionDataSnapshot;
import com.auction.app.server.repository.FileStorageRepository;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.ObjectOutputStream;
import java.io.OutputStreamWriter;
import java.io.Serial;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử tích hợp toàn luồng tắt và mở lại server ({@link ServerLauncher#start(int, Path, boolean)}).
 * Xác nhận tài khoản, danh mục sản phẩm, phiên đấu giá, giá hiện tại, lịch sử đặt giá
 * và lịch đóng phiên quá hạn đều được lưu/khôi phục nguyên vẹn qua Socket thật.
 */
class ServerLauncherPersistenceTest {

    @Test
    void fullEndToEndLifecycleSurvivesServerRestart(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("auction_restart_test.dat");

        String sellerId;
        String bidder1Id;
        String bidder2Id;
        String productInAuctionId;
        String editableProductId;
        String auctionId;

        // ===== CHẶNG 1: Khởi chạy server lần 1, đăng ký, tạo sản phẩm, mở phiên và đặt giá =====
        try (ServerLauncher.ServerInstance server1 = ServerLauncher.start(0, snapshotFile, false)) {
            int port1 = server1.getPort();
            try (TestSocketClient seller = new TestSocketClient(port1);
                 TestSocketClient bidder1 = new TestSocketClient(port1);
                 TestSocketClient bidder2 = new TestSocketClient(port1)) {

                // Đăng ký 1 Seller và 2 Bidder mới qua Socket
                assertTrue(register(seller, "seller_w11", "seller11@test.com", "pass123", "SELLER").success());
                assertTrue(register(bidder1, "bidder_one", "b1@test.com", "pass123", "BIDDER").success());
                assertTrue(register(bidder2, "bidder_two", "b2@test.com", "pass123", "BIDDER").success());

                // Đăng nhập cả 3 tài khoản và ghi nhận ID + vai trò
                LoginResultDTO sellerLogin = login(seller, "seller_w11", "pass123");
                LoginResultDTO bidder1Login = login(bidder1, "bidder_one", "pass123");
                LoginResultDTO bidder2Login = login(bidder2, "bidder_two", "pass123");
                assertTrue(sellerLogin.success());
                assertEquals("SELLER", sellerLogin.role());
                assertTrue(bidder1Login.success());
                assertEquals("BIDDER", bidder1Login.role());
                assertTrue(bidder2Login.success());
                assertEquals("BIDDER", bidder2Login.role());

                sellerId = sellerLogin.userId();
                bidder1Id = bidder1Login.userId();
                bidder2Id = bidder2Login.userId();

                // Seller tạo 2 sản phẩm (1 sản phẩm ART để đưa lên đấu giá, 1 sản phẩm VEHICLE giữ trong kho)
                ProductResultDTO artCreated = createProduct(
                        seller, new ProductInputDTO("ART", "Tranh Hồ Gươm", 1000.0, "Họa sĩ A", null, null));
                assertTrue(artCreated.success());
                productInAuctionId = artCreated.productId();

                ProductResultDTO vehicleCreated = createProduct(
                        seller, new ProductInputDTO("VEHICLE", "Vespa Cổ", 5000.0, null, null, 1978));
                assertTrue(vehicleCreated.success());
                editableProductId = vehicleCreated.productId();

                // Seller mở phiên đấu giá 10 phút cho sản phẩm ART
                seller.send(new NetworkMessage(
                        NetworkMessage.CREATE_AUCTION, new CreateAuctionRequestDTO(productInAuctionId, 10)));
                NetworkMessage createAucMsg = seller.receiveOfType(NetworkMessage.CREATE_AUCTION_RESULT, 3000);
                ProductResultDTO createAucResult = assertInstanceOf(ProductResultDTO.class, createAucMsg.getPayload());
                assertTrue(createAucResult.success());
                auctionId = createAucResult.productId();

                // Kiểm tra file ngay sau phản hồi tạo phiên, trước cả bid đầu tiên lẫn lần lưu khi đóng server.
                AuctionDataSnapshot saved = new FileStorageRepository().load(snapshotFile.toString());
                assertEquals(AuctionStatus.RUNNING, saved.getAuctions().get(auctionId).getStatus());

                // Xác nhận tích hợp Job 4 (inAuctionChecker): sản phẩm đang đấu giá bị chặn sửa/xóa
                seller.send(new NetworkMessage(
                        NetworkMessage.PRODUCT_UPDATE,
                        new ProductUpdateDTO(
                                productInAuctionId,
                                new ProductInputDTO("ART", "Đổi tên trái phép", 999.0, "X", null, null))));
                ProductResultDTO blockedUpdate = assertInstanceOf(
                        ProductResultDTO.class,
                        seller.receiveOfType(NetworkMessage.PRODUCT_RESULT, 3000).getPayload());
                assertFalse(blockedUpdate.success());

                // Trong khi đó sản phẩm VEHICLE chưa đưa lên đấu giá vẫn cập nhật bình thường
                seller.send(new NetworkMessage(
                        NetworkMessage.PRODUCT_UPDATE,
                        new ProductUpdateDTO(
                                editableProductId,
                                new ProductInputDTO("VEHICLE", "Vespa Cổ 1978 VIP", 5500.0, null, null, 1978))));
                ProductResultDTO allowedUpdate = assertInstanceOf(
                        ProductResultDTO.class,
                        seller.receiveOfType(NetworkMessage.PRODUCT_RESULT, 3000).getPayload());
                assertTrue(allowedUpdate.success());

                // Bidder 1 đặt giá hợp lệ 1500.0 -> Bidder 1 nhận BID_RESULT + NEW_BID, Bidder 2 nhận NEW_BID
                bidder1.send(new NetworkMessage(
                        NetworkMessage.PLACE_BID, new BidRequestDTO(auctionId, bidder1Id, 1500.0)));
                assertEquals(1500.0, assertInstanceOf(
                        BidDTO.class, bidder1.receiveOfType(NetworkMessage.BID_RESULT, 3000).getPayload()).amount());
                assertEquals(1500.0, assertInstanceOf(
                        BidDTO.class, bidder1.receiveOfType(NetworkMessage.NEW_BID, 3000).getPayload()).amount());
                BidDTO b2SawFirst = assertInstanceOf(
                        BidDTO.class, bidder2.receiveOfType(NetworkMessage.NEW_BID, 3000).getPayload());
                assertEquals(1500.0, b2SawFirst.amount());

                // Bidder 2 đặt giá hợp lệ 2000.0 -> Bidder 2 nhận BID_RESULT + NEW_BID, Bidder 1 nhận NEW_BID
                bidder2.send(new NetworkMessage(
                        NetworkMessage.PLACE_BID, new BidRequestDTO(auctionId, bidder2Id, 2000.0)));
                assertEquals(2000.0, assertInstanceOf(
                        BidDTO.class, bidder2.receiveOfType(NetworkMessage.BID_RESULT, 3000).getPayload()).amount());
                assertEquals(2000.0, assertInstanceOf(
                        BidDTO.class, bidder2.receiveOfType(NetworkMessage.NEW_BID, 3000).getPayload()).amount());
                BidDTO b1SawSecond = assertInstanceOf(
                        BidDTO.class, bidder1.receiveOfType(NetworkMessage.NEW_BID, 3000).getPayload());
                assertEquals(2000.0, b1SawSecond.amount());

                // Thử đặt giá bằng mức hiện tại (2000.0) -> phải bị từ chối với ERROR
                bidder1.send(new NetworkMessage(
                        NetworkMessage.PLACE_BID, new BidRequestDTO(auctionId, bidder1Id, 2000.0)));
                assertNotNull(bidder1.receiveOfType(NetworkMessage.ERROR, 3000));

                // Đăng ký thêm một tài khoản mới sau khi đã có sản phẩm & phiên để chứng minh không bị ghi đè mất
                assertTrue(register(seller, "extra_user", "extra@test.com", "pass123", "BIDDER").success());
            }
        }

        // Xác nhận file snapshot đã được ghi tồn tại và có dung lượng > 0 sau khi tắt server 1
        assertTrue(Files.exists(snapshotFile));
        assertTrue(Files.size(snapshotFile) > 0);

        // ===== CHẶNG 2: Mở lại server lần 2 từ đúng file snapshot trên và kiểm tra toàn bộ dữ liệu =====
        try (ServerLauncher.ServerInstance server2 = ServerLauncher.start(0, snapshotFile, false)) {
            int port2 = server2.getPort();
            try (TestSocketClient seller = new TestSocketClient(port2);
                 TestSocketClient bidder1 = new TestSocketClient(port2);
                 TestSocketClient bidder2 = new TestSocketClient(port2)) {

                // Kiểm tra đăng nhập lại giữ nguyên đúng userId và role của cả 3 tài khoản
                LoginResultDTO sellerRelogin = login(seller, "seller_w11", "pass123");
                LoginResultDTO bidder1Relogin = login(bidder1, "bidder_one", "pass123");
                LoginResultDTO bidder2Relogin = login(bidder2, "bidder_two", "pass123");
                assertTrue(sellerRelogin.success());
                assertEquals(sellerId, sellerRelogin.userId());
                assertEquals("SELLER", sellerRelogin.role());
                assertTrue(bidder1Relogin.success());
                assertEquals(bidder1Id, bidder1Relogin.userId());
                assertTrue(bidder2Relogin.success());
                assertEquals(bidder2Id, bidder2Relogin.userId());

                // Kiểm tra danh mục sản phẩm của Seller được khôi phục nguyên vẹn (gồm cả bản đã update tên/giá)
                seller.send(new NetworkMessage(NetworkMessage.PRODUCT_LIST, ""));
                NetworkMessage listMsg = seller.receiveOfType(NetworkMessage.PRODUCT_LIST_RESULT, 3000);
                List<?> rawProducts = assertInstanceOf(List.class, listMsg.getPayload());
                assertEquals(2, rawProducts.size());
                List<ProductDetailDTO> products = rawProducts.stream()
                        .map(ProductDetailDTO.class::cast)
                        .toList();
                assertTrue(products.stream().anyMatch(p -> productInAuctionId.equals(p.productId())));
                assertTrue(products.stream().anyMatch(
                        p -> editableProductId.equals(p.productId())
                                && "Vespa Cổ 1978 VIP".equals(p.name())
                                && p.startingPrice() == 5500.0));

                // Kiểm tra sau khi khởi động lại, sản phẩm đang đấu giá vẫn bị chặn xóa
                seller.send(new NetworkMessage(NetworkMessage.PRODUCT_DELETE, productInAuctionId));
                ProductResultDTO blockedDelete = assertInstanceOf(
                        ProductResultDTO.class,
                        seller.receiveOfType(NetworkMessage.PRODUCT_RESULT, 3000).getPayload());
                assertFalse(blockedDelete.success());

                // Kiểm tra chi tiết phiên đấu giá đã khôi phục: giữ đúng giá 2000.0, người thắng tạm thời và 2 lượt bid
                bidder1.send(new NetworkMessage(NetworkMessage.AUCTION_DETAIL, auctionId));
                AuctionDetailDTO detailBefore = assertInstanceOf(
                        AuctionDetailDTO.class,
                        bidder1.receiveOfType(NetworkMessage.AUCTION_DETAIL_RESULT, 3000).getPayload());
                assertEquals(AuctionStatus.RUNNING, detailBefore.auction().status());
                assertEquals(2000.0, detailBefore.auction().currentPrice());
                assertEquals(bidder2Id, detailBefore.auction().winnerBidderId());
                assertEquals(2, detailBefore.bids().size());

                // Kiểm tra phiên còn hạn vẫn tiếp tục nhận lượt đặt giá mới (2500.0) và đồng bộ broadcast 2 client
                bidder1.send(new NetworkMessage(
                        NetworkMessage.PLACE_BID, new BidRequestDTO(auctionId, bidder1Id, 2500.0)));
                BidDTO bid3Result = assertInstanceOf(
                        BidDTO.class, bidder1.receiveOfType(NetworkMessage.BID_RESULT, 3000).getPayload());
                assertEquals(2500.0, bid3Result.amount());
                BidDTO b2SawThird = assertInstanceOf(
                        BidDTO.class, bidder2.receiveOfType(NetworkMessage.NEW_BID, 3000).getPayload());
                assertEquals(2500.0, b2SawThird.amount());

                // Kiểm tra lại lịch sử phiên sau lượt giá thứ 3
                bidder2.send(new NetworkMessage(NetworkMessage.AUCTION_DETAIL, auctionId));
                AuctionDetailDTO detailAfter = assertInstanceOf(
                        AuctionDetailDTO.class,
                        bidder2.receiveOfType(NetworkMessage.AUCTION_DETAIL_RESULT, 3000).getPayload());
                assertEquals(2500.0, detailAfter.auction().currentPrice());
                assertEquals(bidder1Id, detailAfter.auction().winnerBidderId());
                assertEquals(3, detailAfter.bids().size());
            }
        }
    }

    @Test
    void expiredAuctionDuringDowntimeTransitionsToFinishedAfterRestart(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("expired_restart_test.dat");
        Instant deadline;
        String bidderId;

        // Chặng 1: Bật server 1, tạo 2 phiên RUNNING (1 phiên có bid, 1 phiên chưa có bid) rồi tắt trước khi hết hạn
        try (ServerLauncher.ServerInstance server1 = ServerLauncher.start(0, snapshotFile, false)) {
            assertTrue(server1.getAccountService().register(
                    new RegisterRequestDTO("exp_bidder", "exp@test.com", "pass123", "BIDDER")).success());
            bidderId = server1.getAccountService().findByUsername("exp_bidder").orElseThrow().getId();

            assertTrue(server1.getAccountService().register(
                    new RegisterRequestDTO("exp_seller", "es@test.com", "pass123", "SELLER")).success());
            Seller seller = (Seller) server1.getAccountService().findByUsername("exp_seller").orElseThrow();
            Art art1 = new Art("P-EXP-1", seller.getId(), "Tranh Hết Hạn Có Giá", 1000.0, "A");
            Art art2 = new Art("P-EXP-2", seller.getId(), "Tranh Hết Hạn Không Giá", 1000.0, "B");

            // Đặt thời điểm kết thúc sau 800ms để đủ thời gian tắt server 1 khi cả 2 phiên vẫn đang RUNNING
            deadline = Instant.now().plusMillis(800);
            Auction withBid = new Auction("AUC-EXP-WIN", art1, seller, deadline);
            withBid.start();
            // Đặt giá ngoài cửa sổ gia hạn để vẫn mô phỏng phiên hết hạn lúc server tắt.
            withBid.placeBid(1200.0, bidderId, Clock.fixed(deadline.minusSeconds(31), ZoneOffset.UTC));

            Auction withoutBid = new Auction("AUC-EXP-EMPTY", art2, seller, deadline);
            withoutBid.start();

            server1.getAuctionManager().createAuction(withBid);
            server1.getAuctionManager().createAuction(withoutBid);
            assertEquals(AuctionStatus.RUNNING, withBid.getStatus());
            assertEquals(AuctionStatus.RUNNING, withoutBid.getStatus());
        }

        // Chờ tới khi thời gian thực trôi qua mốc deadline trong lúc server đang tắt hoàn toàn
        while (!Instant.now().isAfter(deadline.plusMillis(100))) {
            Thread.sleep(50);
        }

        // Chặng 2: Mở lại server 2 -> kiểm tra AuctionManager tự chốt cả 2 phiên quá hạn về FINISHED
        try (ServerLauncher.ServerInstance server2 = ServerLauncher.start(0, snapshotFile, false)) {
            Auction restoredWithBid = server2.getAuctionManager().getAuction("AUC-EXP-WIN").orElseThrow();
            Auction restoredWithoutBid = server2.getAuctionManager().getAuction("AUC-EXP-EMPTY").orElseThrow();

            // Chờ bộ lập lịch nền hoàn tất đóng phiên ngay lập tức (tối đa 3 giây)
            long waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while ((restoredWithBid.getStatus() != AuctionStatus.FINISHED
                    || restoredWithoutBid.getStatus() != AuctionStatus.FINISHED)
                    && System.nanoTime() < waitDeadline) {
                Thread.sleep(25);
            }

            // Phiên có bid -> FINISHED đúng người thắng và giá chốt 1200.0
            assertEquals(AuctionStatus.FINISHED, restoredWithBid.getStatus());
            assertEquals(1200.0, restoredWithBid.getCurrentPrice());
            assertEquals(bidderId, restoredWithBid.getWinnerBidderId());

            // Phiên chưa có bid -> FINISHED và không có người thắng (winner = null)
            assertEquals(AuctionStatus.FINISHED, restoredWithoutBid.getStatus());
            assertNull(restoredWithoutBid.getWinnerBidderId());

            // Gửi thử PLACE_BID qua Socket vào phiên đã kết thúc -> phải bị từ chối bằng ERROR
            try (TestSocketClient bidder = new TestSocketClient(server2.getPort())) {
                assertTrue(login(bidder, "exp_bidder", "pass123").success());
                bidder.send(new NetworkMessage(
                        NetworkMessage.PLACE_BID, new BidRequestDTO("AUC-EXP-WIN", bidderId, 1500.0)));
                assertNotNull(bidder.receiveOfType(NetworkMessage.ERROR, 3000));
            }
        }
    }

    @Test
    void emptyAndCorruptedSnapshotsStartServerCleanly(@TempDir Path tempDir) throws Exception {
        // Trường hợp 1: File snapshot rỗng (0 byte) -> server vẫn khởi động bình thường
        Path emptyFile = tempDir.resolve("empty_server.dat");
        Files.createFile(emptyFile);
        try (ServerLauncher.ServerInstance server = ServerLauncher.start(0, emptyFile, false);
             TestSocketClient client = new TestSocketClient(server.getPort())) {
            LoginResultDTO adminLogin = login(client, "admin", "admin123");
            assertTrue(adminLogin.success());
            assertEquals("ADMIN", adminLogin.role());
        }

        // Trường hợp 2: File snapshot hỏng (byte rác) -> server không sập, vẫn đăng ký và ghi đè lại file sạch
        Path corruptFile = tempDir.resolve("corrupt_server.dat");
        Files.writeString(corruptFile, "this-is-corrupted-binary-content");
        try (ServerLauncher.ServerInstance server = ServerLauncher.start(0, corruptFile, false);
             TestSocketClient client = new TestSocketClient(server.getPort())) {
            assertTrue(register(client, "clean_after_corrupt", "c@test.com", "pass123", "BIDDER").success());
        }

        // Khởi động lại lần nữa từ chính file đó để xác nhận dữ liệu mới đã thay thế sạch file hỏng
        try (ServerLauncher.ServerInstance restarted = ServerLauncher.start(0, corruptFile, false);
             TestSocketClient client = new TestSocketClient(restarted.getPort())) {
            LoginResultDTO relogin = login(client, "clean_after_corrupt", "pass123");
            assertTrue(relogin.success());
            assertEquals("BIDDER", relogin.role());
        }
    }

    @Test
    void failedRegisterDoesNotPublishAccountAndAllowsRetry(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = Files.createDirectory(tempDir.resolve("blocked.dat"));
        Files.writeString(snapshotFile.resolve("marker"), "blocked");
        String username = "retry_bidder";
        String email = "retry@test.com";
        String password = "pass123";

        try (var server = ServerLauncher.start(0, snapshotFile);
             var client = new TestSocketClient(server.getPort())) {
            assertFalse(register(client, username, email, password, "BIDDER").success());
            assertFalse(login(client, username, password).success());
            assertTrue(server.getAccountService().findByUsername(username).isEmpty());
            assertEquals(1, server.getAccountService().getAllUsers().size());
        }

        Files.move(snapshotFile, tempDir.resolve("blocked-directory"));
        try (var server = ServerLauncher.start(0, snapshotFile);
             var client = new TestSocketClient(server.getPort())) {
            assertFalse(login(client, username, password).success());
            assertTrue(register(client, username, email, password, "BIDDER").success());
        }
        try (var server = ServerLauncher.start(0, snapshotFile);
             var client = new TestSocketClient(server.getPort())) {
            assertTrue(login(client, username, password).success());
        }
    }

    @Test
    void failedSnapshotLeavesAuctionUnpublishedAndCatalogUnchanged(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("snapshot.dat");
        try (var server = ServerLauncher.start(0, snapshotFile);
             var client = new TestSocketClient(server.getPort())) {
            assertTrue(register(client, "seller_retry", "seller@test.com", "pass123", "SELLER").success());
            LoginResultDTO login = login(client, "seller_retry", "pass123");
            assertTrue(login.success());
            ProductInputDTO product = new ProductInputDTO("ART", "Original", 1000.0, "Artist", null, null);
            ProductResultDTO created = createProduct(client, product);
            assertTrue(created.success());
            String productId = created.productId();

            Path backup = Files.move(snapshotFile, tempDir.resolve("backup.dat"));
            Files.createDirectory(snapshotFile);
            Files.writeString(snapshotFile.resolve("marker"), "blocked");

            assertFalse(createAuction(client, productId).success());
            assertTrue(server.getAuctionManager().getAllAuctions().isEmpty());

            assertFalse(createProduct(client, product).success());
            assertEquals(1, server.getProductStore().size());
            Seller seller = assertInstanceOf(Seller.class,
                    server.getAccountService().findById(login.userId()).orElseThrow());
            assertEquals(List.of(productId), seller.getProducts().stream().map(item -> item.getId()).toList());

            Files.move(snapshotFile, tempDir.resolve("blocked-directory"));
            Files.move(backup, snapshotFile);
            ProductResultDTO retried = createAuction(client, productId);
            assertTrue(retried.success());
            AuctionDataSnapshot saved = new FileStorageRepository().load(snapshotFile.toString());
            assertEquals(1, saved.getAuctions().size());
            assertTrue(saved.getAuctions().containsKey(retried.productId()));
        }
    }

    @Test
    void savingSnapshotCopiesSellerProductsBeforeSerialization(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("concurrent.dat");
        FileStorageRepository repository = new FileStorageRepository();
        try (var server = ServerLauncher.start(0, snapshotFile);
             var executor = Executors.newSingleThreadExecutor()) {
            var service = server.getAccountService();
            assertTrue(service.register(
                    new RegisterRequestDTO("seller_race", "seller@test.com", "pass123", "SELLER")).success());
            Seller seller = assertInstanceOf(Seller.class, service.findByUsername("seller_race").orElseThrow());
            BlockingArt first = new BlockingArt(seller.getId());
            seller.addProduct(first);

            var pendingSave = executor.submit(server::saveSnapshot);
            try {
                assertTrue(first.writeStarted.await(5, TimeUnit.SECONDS));
                seller.addProduct(new Art("second", seller.getId(), "Second", 20.0, "Artist"));
            } finally {
                first.continueWrite.countDown();
            }
            pendingSave.get(5, TimeUnit.SECONDS);

            AuctionDataSnapshot firstSnapshot = repository.load(snapshotFile.toString());
            Seller savedSeller = assertInstanceOf(Seller.class, firstSnapshot.getUsers().get(seller.getId()));
            assertEquals(List.of("first"), savedSeller.getProducts().stream().map(item -> item.getId()).toList());

            server.saveSnapshot();
            AuctionDataSnapshot secondSnapshot = repository.load(snapshotFile.toString());
            Seller updatedSeller = assertInstanceOf(Seller.class, secondSnapshot.getUsers().get(seller.getId()));
            assertEquals(2, updatedSeller.getProducts().size());
        }
    }

    @Test
    void restoresLegacyProductStoredOnlyInAuction(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("legacy.dat");
        Seller seller = new Seller("SEL-1001", "legacy_seller", "pass123", "seller@test.com");
        Art product = new Art("legacy-product", seller.getId(), "Legacy", 100.0, "Artist");
        Auction auction = new Auction("legacy-auction", product, seller, Instant.now().plusSeconds(120));
        auction.start();
        var snapshot = new AuctionDataSnapshot(
                Map.of(seller.getId(), seller), null, Map.of(auction.getAuctionId(), auction));
        new FileStorageRepository().save(snapshotFile.toString(), snapshot);

        try (var server = ServerLauncher.start(0, snapshotFile)) {
            Auction restored = server.getAuctionManager().getAuction(auction.getAuctionId()).orElseThrow();
            Seller restoredSeller = assertInstanceOf(Seller.class,
                    server.getAccountService().findById(seller.getId()).orElseThrow());
            assertSame(restored.getProduct(), server.getProductStore().get(product.getId()));
            assertEquals(List.of(restored.getProduct()), restoredSeller.getProducts());
        }
    }

    @Test
    void completeCatalogDoesNotReviveDeletedProductFromFinishedAuction(@TempDir Path tempDir) throws Exception {
        Path snapshotFile = tempDir.resolve("modern.dat");
        Seller seller = new Seller("SEL-1001", "seller_deleted", "pass123", "seller@test.com");
        Art product = new Art("deleted-product", seller.getId(), "Deleted", 100.0, "Artist");
        Auction auction = new Auction("finished-auction", product, seller, Instant.now().plusSeconds(120));
        auction.start();
        auction.finish();
        var snapshot = new AuctionDataSnapshot(
                Map.of(seller.getId(), seller), Map.of(), Map.of(auction.getAuctionId(), auction));
        new FileStorageRepository().save(snapshotFile.toString(), snapshot);

        try (var server = ServerLauncher.start(0, snapshotFile)) {
            assertTrue(server.getProductStore().isEmpty());
            Auction restored = server.getAuctionManager().getAuction(auction.getAuctionId()).orElseThrow();
            assertEquals(product.getId(), restored.getProduct().getId());
            assertEquals(AuctionStatus.FINISHED, restored.getStatus());
        }
    }

    private static ProductResultDTO createAuction(TestSocketClient seller, String productId) throws Exception {
        seller.send(new NetworkMessage(NetworkMessage.CREATE_AUCTION, new CreateAuctionRequestDTO(productId, 10)));
        NetworkMessage response = seller.receiveOfType(NetworkMessage.CREATE_AUCTION_RESULT, 3000);
        assertNotNull(response);
        return assertInstanceOf(ProductResultDTO.class, response.getPayload());
    }

    private static final class BlockingArt extends Art {
        @Serial
        private static final long serialVersionUID = 1L;
        private final transient CountDownLatch writeStarted = new CountDownLatch(1);
        private final transient CountDownLatch continueWrite = new CountDownLatch(1);

        private BlockingArt(String sellerId) {
            super("first", sellerId, "First", 10.0, "Artist");
        }

        @Serial
        private void writeObject(ObjectOutputStream out) throws IOException {
            writeStarted.countDown();
            try {
                if (!continueWrite.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting for product change.");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException(exception);
            }
            out.defaultWriteObject();
        }
    }

    // Gửi yêu cầu REGISTER và đợi phản hồi REGISTER_RESULT tương ứng
    private static RegisterResultDTO register(
            TestSocketClient client,
            String username,
            String email,
            String password,
            String role) throws Exception {
        client.send(new NetworkMessage(
                NetworkMessage.REGISTER, new RegisterRequestDTO(username, email, password, role)));
        NetworkMessage msg = client.receiveOfType(NetworkMessage.REGISTER_RESULT, 3000);
        assertNotNull(msg, "Không nhận được REGISTER_RESULT.");
        return assertInstanceOf(RegisterResultDTO.class, msg.getPayload());
    }

    // Gửi yêu cầu LOGIN và đợi phản hồi LOGIN_RESULT tương ứng
    private static LoginResultDTO login(
            TestSocketClient client,
            String username,
            String password) throws Exception {
        client.send(new NetworkMessage(NetworkMessage.LOGIN, new LoginDTO(username, password)));
        NetworkMessage msg = client.receiveOfType(NetworkMessage.LOGIN_RESULT, 3000);
        assertNotNull(msg, "Không nhận được LOGIN_RESULT.");
        return assertInstanceOf(LoginResultDTO.class, msg.getPayload());
    }

    // Gửi yêu cầu PRODUCT_CREATE và đợi phản hồi PRODUCT_RESULT tương ứng
    private static ProductResultDTO createProduct(
            TestSocketClient client,
            ProductInputDTO input) throws Exception {
        client.send(new NetworkMessage(NetworkMessage.PRODUCT_CREATE, input));
        NetworkMessage msg = client.receiveOfType(NetworkMessage.PRODUCT_RESULT, 3000);
        assertNotNull(msg, "Không nhận được PRODUCT_RESULT.");
        return assertInstanceOf(ProductResultDTO.class, msg.getPayload());
    }

    /**
     * Client Socket gọn nhẹ chỉ dùng trong test: có luồng đọc nền đẩy thông điệp vào BlockingQueue
     * để lọc chính xác loại message mong muốn ngay cả khi broadcast (NEW_BID) đến xen kẽ với response.
     */
    private static final class TestSocketClient implements AutoCloseable {
        private final Socket socket;
        private final BufferedWriter out;
        private final BufferedReader in;
        private final BlockingQueue<NetworkMessage> inbox = new LinkedBlockingQueue<>();
        private volatile boolean running = true;

        private TestSocketClient(int port) throws Exception {
            socket = new Socket("localhost", port);
            out = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            Thread reader = new Thread(() -> {
                try {
                    while (running) {
                        NetworkMessage message = NetworkMessageJsonCodec.readMessage(in);
                        if (message == null) {
                            break;
                        }
                        inbox.offer(message);
                    }
                } catch (Exception ignored) {
                    // Đóng socket kết thúc vòng lặp đọc
                }
            }, "test-socket-reader");
            reader.setDaemon(true);
            reader.start();
        }

        private void send(NetworkMessage message) throws Exception {
            NetworkMessageJsonCodec.writeMessage(out, message);
        }

        // Lấy thông điệp đầu tiên khớp với loại mong đợi trong khoảng timeout; giữ lại các thông điệp khác loại
        private NetworkMessage receiveOfType(String expectedType, long timeoutMs) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            List<NetworkMessage> deferred = new ArrayList<>();
            try {
                while (true) {
                    long remainingNanos = deadline - System.nanoTime();
                    if (remainingNanos <= 0) {
                        return null;
                    }
                    NetworkMessage msg = inbox.poll(remainingNanos, TimeUnit.NANOSECONDS);
                    if (msg == null) {
                        return null;
                    }
                    if (expectedType.equals(msg.getType())) {
                        return msg;
                    }
                    deferred.add(msg);
                }
            } finally {
                // Đưa lại các thông điệp khác loại (ví dụ NEW_BID xen kẽ) về cuối hàng đợi để test không mất sự kiện
                inbox.addAll(deferred);
            }
        }

        @Override
        public void close() throws Exception {
            running = false;
            socket.close();
        }
    }
}
