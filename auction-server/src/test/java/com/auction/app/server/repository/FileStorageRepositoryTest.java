package com.auction.app.server.repository;

import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Artifact;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.product.Vehicle;
import com.auction.app.common.model.user.Admin;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử đơn vị cho {@link FileStorageRepository} và {@link AuctionDataSnapshot}.
 */
class FileStorageRepositoryTest {

    @Test
    void saveAndLoadSnapshotSuccessfully(@TempDir File tempDir) throws Exception {
        File file = new File(tempDir, "snapshot.dat");
        FileStorageRepository repository = new FileStorageRepository();

        // Lưu thử snapshot chỉ chứa 1 tài khoản Bidder rồi đọc lại kiểm tra tên đăng nhập
        Map<String, User> users = new HashMap<>();
        users.put("u1", new Bidder("u1", "testuser", "p123", "t@example.com"));

        AuctionDataSnapshot snapshot = new AuctionDataSnapshot(users, null, null);
        repository.save(file.getAbsolutePath(), snapshot);

        AuctionDataSnapshot loaded = repository.load(file.getAbsolutePath());
        assertNotNull(loaded);
        assertEquals(1, loaded.getUsers().size());
        assertEquals("testuser", loaded.getUsers().get("u1").getUsername());
    }

    @Test
    void saveAndLoadAllThreeDomainsWithBidHistory(@TempDir Path tempDir) throws Exception {
        // Chuẩn bị dữ liệu đủ cả 3 miền: tài khoản (Admin/Seller/Bidder), sản phẩm (3 loại) và phiên có lịch sử giá
        Path file = tempDir.resolve("full_snapshot.dat");
        FileStorageRepository repository = new FileStorageRepository();

        Admin admin = new Admin("admin-001", "admin", User.hashPassword("admin123"), "admin@test.com");
        Seller seller = new Seller("SEL-1001", "seller_a", User.hashPassword("pass123"), "s@test.com");
        Bidder bidder = new Bidder("BID-1001", "bidder_a", User.hashPassword("pass123"), "b@test.com");

        Art art = new Art("PROD-1", seller.getId(), "Tranh sơn dầu", 1000.0, "Họa sĩ A");
        Artifact artifact = new Artifact("PROD-2", seller.getId(), "Bình cổ", 2000.0, "Bát Tràng");
        Vehicle vehicle = new Vehicle("PROD-3", seller.getId(), "Xe cổ", 3000.0, 1985);

        Auction auction = new Auction("AUC-100", art, seller, Instant.now().plusSeconds(600));
        auction.start();
        auction.placeBid(1200.0, bidder.getId());
        auction.placeBid(1500.0, bidder.getId());

        Map<String, User> users = Map.of(admin.getId(), admin, seller.getId(), seller, bidder.getId(), bidder);
        Map<String, Product> products = Map.of(art.getId(), art, artifact.getId(), artifact, vehicle.getId(), vehicle);
        Map<String, Auction> auctions = Map.of(auction.getAuctionId(), auction);

        // Ghi toàn bộ snapshot xuống đĩa rồi giải tuần tự hóa lại
        repository.save(file.toString(), new AuctionDataSnapshot(users, products, auctions));
        AuctionDataSnapshot loaded = repository.load(file.toString());

        // Xác nhận đủ cả 3 bản đồ dữ liệu, trạng thái phiên, giá hiện tại và toàn bộ lịch sử đặt giá
        assertNotNull(loaded);
        assertEquals(3, loaded.getUsers().size());
        assertEquals(3, loaded.getProducts().size());
        assertEquals(1, loaded.getAuctions().size());

        Auction restoredAuction = loaded.getAuctions().get("AUC-100");
        assertNotNull(restoredAuction);
        assertEquals(AuctionStatus.RUNNING, restoredAuction.getStatus());
        assertEquals(1500.0, restoredAuction.getCurrentPrice());
        assertEquals(2, restoredAuction.getBidHistory().size());
        assertEquals(bidder.getId(), restoredAuction.getWinnerBidderId());
    }

    @Test
    void loadNonExistentOrEmptyFileReturnsNullAndCorruptedThrows(@TempDir Path tempDir) throws Exception {
        FileStorageRepository repository = new FileStorageRepository();

        // Trường hợp 1: File chưa tồn tại -> trả null
        Path missing = tempDir.resolve("does-not-exist.dat");
        assertNull(repository.load(missing.toString()));

        // Trường hợp 2: File rỗng 0 byte -> trả null thay vì ném EOFException
        Path empty = tempDir.resolve("empty.dat");
        Files.createFile(empty);
        assertNull(repository.load(empty.toString()));

        // Trường hợp 3: File hỏng chứa byte rác -> ném IOException để tầng trên ghi log và khởi tạo sạch
        Path corrupted = tempDir.resolve("corrupted.dat");
        Files.writeString(corrupted, "du-lieu-khong-phai-java-serialized-stream");
        assertThrows(IOException.class, () -> repository.load(corrupted.toString()));
    }

    @Test
    void snapshotReadObjectNormalizesLegacyNullMaps() throws Exception {
        // Giả lập một đối tượng snapshot đời cũ có cả 3 trường map bị null bằng reflection trước khi serialize
        AuctionDataSnapshot legacy = new AuctionDataSnapshot();
        for (String fieldName : List.of("users", "products", "auctions")) {
            Field field = AuctionDataSnapshot.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(legacy, null);
        }

        // Tuần tự hóa và giải tuần tự hóa để kích hoạt readObject() phòng thủ của AuctionDataSnapshot
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(legacy);
        }
        AuctionDataSnapshot restored;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            restored = (AuctionDataSnapshot) ois.readObject();
        }

        // Kiểm tra sau khi đọc lại không có map nào bị null và các setter cũng tự chuẩn hóa null
        assertNotNull(restored.getUsers());
        assertNotNull(restored.getProducts());
        assertNotNull(restored.getAuctions());
        restored.setUsers(null);
        restored.setProducts(null);
        restored.setAuctions(null);
        assertNotNull(restored.getUsers());
        assertNotNull(restored.getProducts());
        assertNotNull(restored.getAuctions());
    }

    @Test
    void concurrentSavesAndLoadsRemainConsistentWithoutTempFileLeaks(@TempDir Path tempDir) throws Exception {
        // Kiểm thử ghi và đọc đồng thời từ 8 luồng song song trên cùng một đường dẫn file snapshot
        Path file = tempDir.resolve("concurrent.dat");
        FileStorageRepository repository = new FileStorageRepository();

        // Ghi sẵn bản snapshot ban đầu để các luồng đọc luôn đọc được dữ liệu hợp lệ
        Map<String, User> initialUsers = Map.of(
                "u0", new Bidder("u0", "user0", "pass123", "u0@test.com"));
        repository.save(file.toString(), new AuctionDataSnapshot(initialUsers, null, null));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            // Tạo 20 tác vụ ghi và 20 tác vụ đọc xen kẽ chạy cùng lúc
            for (int i = 0; i < 40; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    startGate.await();
                    if (index % 2 == 0) {
                        Map<String, User> users = Map.of(
                                "u" + index,
                                new Bidder("u" + index, "user" + index, "pass123", "u" + index + "@test.com"));
                        repository.save(file.toString(), new AuctionDataSnapshot(users, null, null));
                    } else {
                        AuctionDataSnapshot loaded = repository.load(file.toString());
                        assertNotNull(loaded);
                        assertEquals(1, loaded.getUsers().size());
                    }
                    return null;
                }));
            }
            startGate.countDown();

            // Đợi toàn bộ 40 tác vụ hoàn tất mà không phát sinh bất kỳ ngoại lệ I/O hay hỏng dữ liệu nào
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        // Xác nhận sau khi ghi song song không để sót lại bất kỳ file tạm .tmp nào trong thư mục
        try (var files = Files.list(tempDir)) {
            long strayTempFiles = files
                    .filter(path -> path.getFileName().toString().endsWith(".tmp"))
                    .count();
            assertEquals(0, strayTempFiles, "Không được để sót file .tmp sau khi lưu đồng thời.");
        }
        assertTrue(Files.exists(file));
    }

    @Test
    void saveAndLoadValidateArguments() {
        FileStorageRepository repository = new FileStorageRepository();

        assertThrows(IllegalArgumentException.class, () -> repository.save(null, "data"));
        assertThrows(IllegalArgumentException.class, () -> repository.save("", "data"));
        assertThrows(IllegalArgumentException.class, () -> repository.save("path", null));

        assertThrows(IllegalArgumentException.class, () -> repository.load(null));
        assertThrows(IllegalArgumentException.class, () -> repository.load("  "));
    }
}
