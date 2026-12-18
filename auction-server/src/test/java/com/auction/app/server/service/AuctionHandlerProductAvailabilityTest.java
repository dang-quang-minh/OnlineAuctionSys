package com.auction.app.server.service;

import com.auction.app.common.dto.BidRequestDTO;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuctionHandlerProductAvailabilityTest {

    private AuctionManager manager;
    private AuctionHandler handler;
    private Seller seller;
    private Bidder bidder;
    private Product product;

    // Khởi tạo môi trường và dữ liệu mẫu (manager, handler, người bán, người mua, sản phẩm) trước mỗi test.
    @BeforeEach
    void setUp() {
        manager = AuctionManager.createNew();
        handler = new AuctionHandler(manager);
        seller = new Seller("SELLER-1", "seller1", "hash", "User1@gmail.com");
        bidder = new Bidder("BIDDER-1", "bidder1", "hash", "Bidder1@gmail.com");
        product = new Art("PROD-1", seller.getId(), "Tranh sơn dầu", 10_000, "Họa sĩ A");
    }

    // Giải phóng tài nguyên và tắt bộ lập lịch của AuctionManager sau khi kết thúc mỗi test.
    @AfterEach
    void tearDown() {
        manager.close();
    }

    // Kiểm tra từ chối mở phiên mới khi sản phẩm đang được đấu giá ở một phiên khác (OPEN/RUNNING).
    @Test
    void rejectsNewAuctionWhenProductIsCurrentlyActive() {
        handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product);

        assertThrows(IllegalStateException.class, () ->
                handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product));
    }

    // Kiểm tra từ chối mở phiên mới khi sản phẩm đã kết thúc đấu giá và có người thắng ở phiên trước.
    @Test
    void rejectsNewAuctionWhenProductAlreadyHasWinner() throws Exception {
        var first = handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product);
        manager.processBid(first.auctionId(), new BidRequestDTO(first.auctionId(), bidder.getId(), 15_000));
        manager.getAuction(first.auctionId()).orElseThrow().finish();

        assertThrows(IllegalStateException.class, () ->
                handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product));
    }

    // Kiểm tra cho phép mở phiên đấu giá mới khi phiên trước của sản phẩm kết thúc nhưng không có ai đặt giá.
    @Test
    void allowsNewAuctionWhenPreviousAuctionFinishedWithNoBids() {
        var first = handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product);
        manager.getAuction(first.auctionId()).orElseThrow().finish();

        assertDoesNotThrow(() ->
                handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product));
    }

    // Kiểm tra cho phép mở phiên đấu giá mới khi phiên trước của sản phẩm đã bị hủy (CANCELLED).
    @Test
    void allowsNewAuctionWhenPreviousAuctionWasCancelled() {
        var first = handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product);
        manager.cancelAuction(first.auctionId());

        assertDoesNotThrow(() ->
                handler.createAuction(new CreateAuctionRequestDTO(product.getId(), 10), seller, product));
    }
}