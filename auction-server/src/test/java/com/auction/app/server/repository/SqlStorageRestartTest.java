package com.auction.app.server.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.server.service.AccountService;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlStorageRestartTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldRestoreUsersProductsAuctionsAndBidsAfterServerRestart() throws Exception {
        String dbPath = tempDir.resolve("auction_restart.db").toString();

        // 1. Giả lập Server chạy lần 1: tạo tài khoản, khóa 1 user, tạo sản phẩm, mở phiên và đặt 2 lượt bid
        SqlStorageRepository repoBeforeRestart = new SqlStorageRepository();
        AccountService accountBefore = new AccountService(repoBeforeRestart, dbPath);

        var resSeller = accountBefore.register(
                new RegisterRequestDTO("seller01", "seller@test.com", "secret123", "SELLER"));
        assertTrue(resSeller.success(), "Đăng ký seller01 thất bại: " + resSeller.message());

        var resBidder1 = accountBefore.register(
                new RegisterRequestDTO("bidder01", "bidder1@test.com", "secret123", "BIDDER"));
        assertTrue(resBidder1.success(), "Đăng ký bidder01 thất bại: " + resBidder1.message());

        var resBidder2 = accountBefore.register(
                new RegisterRequestDTO("bidder02", "bidder2@test.com", "secret123", "BIDDER"));
        assertTrue(resBidder2.success(), "Đăng ký bidder02 thất bại: " + resBidder2.message());

        Seller seller = (Seller) accountBefore.findByUsername("seller01").orElseThrow();
        Bidder bidder1 = (Bidder) accountBefore.findByUsername("bidder01").orElseThrow();
        Bidder bidder2 = (Bidder) accountBefore.findByUsername("bidder02").orElseThrow();

        accountBefore.lockUser("bidder02");

        Art painting = new Art("PRD-01", seller.getId(), "Starry Night Replica", 500.0, "Van Gogh");
        Auction auction = new Auction("AUC-01", painting, seller, Instant.now().plusSeconds(3600));
        auction.start();
        auction.placeBid(650.0, bidder1.getId());
        auction.placeBid(800.0, bidder1.getId());

        repoBeforeRestart.save(
                dbPath,
                new AuctionDataSnapshot(
                        accountBefore.getAllUsers(),
                        Map.of(painting.getId(), painting),
                        Map.of(auction.getAuctionId(), auction)));

        // 2. Giả lập tắt Server và khởi động lại bằng instance Repository + AccountService mới hoàn toàn
        SqlStorageRepository repoAfterRestart = new SqlStorageRepository();
        AccountService accountAfter = new AccountService(repoAfterRestart, dbPath);
        AuctionDataSnapshot restored = repoAfterRestart.load(dbPath);

        assertNotNull(restored);
        assertEquals(4, restored.getUsers().size()); // admin + 3 user đăng ký
        assertFalse(accountAfter.findByUsername("bidder02").orElseThrow().isActive());
        assertTrue(accountAfter.findByUsername("bidder01").orElseThrow().isActive());

        Product restoredProduct = restored.getProducts().get("PRD-01");
        assertNotNull(restoredProduct);
        assertEquals("Starry Night Replica", restoredProduct.getName());
        assertEquals("Van Gogh", ((Art) restoredProduct).getArtist());

        Auction restoredAuction = restored.getAuctions().get("AUC-01");
        assertNotNull(restoredAuction);
        assertEquals(AuctionStatus.RUNNING, restoredAuction.getStatus());
        assertEquals(800.0, restoredAuction.getCurrentPrice(), 0.001);
        assertEquals(2, restoredAuction.getBidHistory().size());
        assertEquals(bidder1.getId(), restoredAuction.getWinnerBidderId());
    }
}