package com.auction.app.server.service;

import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import com.auction.app.server.repository.AuctionDataSnapshot;
import com.auction.app.server.repository.SqlStorageRepository;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử đơn vị cho {@link AccountService}: đăng ký, đăng nhập, khóa tài khoản và lưu/khôi phục snapshot.
 */
class AccountServiceTest {

    @Test
    void seededAccountsCanAuthenticate() {
        AccountService service = new AccountService();

        LoginResultDTO adminResult = service.login(new LoginDTO("admin", "admin123"));
        assertTrue(adminResult.success());
        assertEquals("ADMIN", adminResult.role());
        assertNotNull(adminResult.userId());
    }

    @Test
    void loginWithWrongPasswordFails() {
        AccountService service = new AccountService();

        LoginResultDTO result = service.login(new LoginDTO("admin", "wrongpassword"));
        assertFalse(result.success());
        assertEquals("Tên đăng nhập hoặc mật khẩu không chính xác.", result.message());
    }

    @Test
    void loginWithNonExistentUserFails() {
        AccountService service = new AccountService();

        LoginResultDTO result = service.login(new LoginDTO("nonexistent", "pass"));
        assertFalse(result.success());
    }

    @Test
    void loginWithEmptyOrNullFieldsFails() {
        AccountService service = new AccountService();

        assertFalse(service.login(null).success());
        assertFalse(service.login(new LoginDTO("", "pass")).success());
        assertFalse(service.login(new LoginDTO("admin", "")).success());
    }

    @Test
    void registerNewBidderSuccessfully() {
        AccountService service = new AccountService();

        RegisterRequestDTO request = new RegisterRequestDTO(
                "john_bidder", "john@example.com", "pass123", "BIDDER");
        RegisterResultDTO result = service.register(request);

        assertTrue(result.success());
        assertEquals("Đăng ký thành công.", result.message());

        LoginResultDTO loginResult = service.login(new LoginDTO("john_bidder", "pass123"));
        assertTrue(loginResult.success());
        assertEquals("BIDDER", loginResult.role());

        Optional<User> userOpt = service.findByUsername("john_bidder");
        assertTrue(userOpt.isPresent());
        assertEquals("john@example.com", userOpt.get().getEmail());
    }

    @Test
    void registerNewSellerSuccessfully() {
        AccountService service = new AccountService();

        RegisterRequestDTO request = new RegisterRequestDTO(
                "mary_seller", "mary@example.com", "pass123", "SELLER");
        RegisterResultDTO result = service.register(request);

        assertTrue(result.success());

        LoginResultDTO loginResult = service.login(new LoginDTO("mary_seller", "pass123"));
        assertTrue(loginResult.success());
        assertEquals("SELLER", loginResult.role());
    }

    @Test
    void registerWithDuplicateUsernameFails() {
        AccountService service = new AccountService();

        RegisterRequestDTO request1 = new RegisterRequestDTO(
                "firstuser", "first@example.com", "pass123", "BIDDER");
        assertTrue(service.register(request1).success());

        RegisterRequestDTO request2 = new RegisterRequestDTO(
                "firstuser", "demo2@example.com", "newpass123", "BIDDER");
        RegisterResultDTO result = service.register(request2);

        assertFalse(result.success());
        assertEquals("Tên đăng nhập đã tồn tại.", result.message());

        // Kiểm tra không phân biệt hoa thường
        RegisterRequestDTO requestUpper = new RegisterRequestDTO(
                "FIRSTUSER", "demo3@example.com", "newpass123", "BIDDER");
        assertFalse(service.register(requestUpper).success());
    }

    @Test
    void registerValidationErrors() {
        AccountService service = new AccountService();

        // Null request
        assertFalse(service.register(null).success());

        // Username quá ngắn
        assertFalse(service.register(new RegisterRequestDTO(
                "ab", "ab@test.com", "pass123", "BIDDER")).success());

        // Username chứa ký tự đặc biệt hoặc khoảng trắng
        assertFalse(service.register(new RegisterRequestDTO(
                "user name", "u@test.com", "pass123", "BIDDER")).success());
        assertFalse(service.register(new RegisterRequestDTO(
                "user#name", "u@test.com", "pass123", "BIDDER")).success());

        // Password quá ngắn (< 6 ký tự)
        assertFalse(service.register(new RegisterRequestDTO(
                "validuser", "val@test.com", "12345", "BIDDER")).success());

        // Password chứa khoảng trắng
        assertFalse(service.register(new RegisterRequestDTO(
                "validuser", "val@test.com", "pass 123", "BIDDER")).success());

        // Email không hợp lệ hoặc chứa ký tự đặc biệt không đúng chuẩn (như #)
        assertFalse(service.register(new RegisterRequestDTO(
                "validuser", "no-at-sign", "pass123", "BIDDER")).success());
        assertFalse(service.register(new RegisterRequestDTO(
                "validuser", "mr.dang#@gmail.com", "pass123", "BIDDER")).success());
        assertFalse(service.register(new RegisterRequestDTO(
                "validuser", "test@domain", "pass123", "BIDDER")).success());

        // Role không hợp lệ
        RegisterResultDTO invalidRoleResult = service.register(new RegisterRequestDTO(
                "validuser", "val@test.com", "pass123", "HACKER"));
        assertFalse(invalidRoleResult.success());
        assertEquals("Vai trò không hợp lệ. Chỉ chấp nhận BIDDER hoặc SELLER.",
                invalidRoleResult.message());
    }

    @Test
    void persistenceSavesAndRestoresUsers(@TempDir File tempDir) {
        String storagePath = new File(tempDir, "accounts.db").getAbsolutePath();
        SqlStorageRepository repository = new SqlStorageRepository();

        AccountService service1 = new AccountService(repository, storagePath);
        RegisterResultDTO reg = service1.register(new RegisterRequestDTO(
                "persisted_user", "persist@test.com", "secret", "BIDDER"));
        assertTrue(reg.success());

        // Khởi tạo một AccountService mới đọc từ cùng đường dẫn cơ sở dữ liệu SQLite
        AccountService service2 = new AccountService(repository, storagePath);
        LoginResultDTO loginResult = service2.login(new LoginDTO("persisted_user", "secret"));

        assertTrue(loginResult.success());
        assertEquals("BIDDER", loginResult.role());
    }

    @Test
    void registerAndLockPreserveExistingProductsAndAuctionsInSnapshot(@TempDir Path tempDir) throws Exception {
        // Tạo sẵn cơ sở dữ liệu đã có 1 sản phẩm và 1 phiên đấu giá đang chạy kèm lượt đặt giá
        String storagePath = tempDir.resolve("shared_snapshot.db").toString();
        SqlStorageRepository repository = new SqlStorageRepository();

        Seller seller = new Seller("SEL-1001", "seller_keep", User.hashPassword("pass123"), "s@test.com");
        Art product = new Art("PROD-KEEP", seller.getId(), "Tranh quý", 1000.0, "Họa sĩ");
        Auction auction = new Auction("AUC-KEEP", product, seller, Instant.now().plusSeconds(600));
        auction.start();
        auction.placeBid(1500.0, "BID-1001");

        AuctionDataSnapshot initial = new AuctionDataSnapshot(
                Map.of(seller.getId(), seller),
                Map.of(product.getId(), product),
                Map.of(auction.getAuctionId(), auction));
        repository.save(storagePath, initial);

        // Khởi tạo AccountService trên cùng DB rồi đăng ký thêm user mới và khóa user
        AccountService service = new AccountService(repository, storagePath);
        assertTrue(service.register(new RegisterRequestDTO(
                "new_bidder", "new@test.com", "pass123", "BIDDER")).success());
        assertTrue(service.lockUser("new_bidder"));

        // Đọc trực tiếp SQLite để xác nhận sản phẩm & phiên cũ KHÔNG bị ghi đè mất
        AuctionDataSnapshot afterAccountWrites = repository.load(storagePath);
        assertNotNull(afterAccountWrites);
        assertTrue(afterAccountWrites.getUsers().values().stream()
                .anyMatch(u -> "new_bidder".equals(u.getUsername())));
        assertEquals(1, afterAccountWrites.getProducts().size());
        assertNotNull(afterAccountWrites.getProducts().get("PROD-KEEP"));
        assertEquals(1, afterAccountWrites.getAuctions().size());
        assertEquals(1500.0, afterAccountWrites.getAuctions().get("AUC-KEEP").getCurrentPrice());
        assertEquals(1, afterAccountWrites.getAuctions().get("AUC-KEEP").getBidHistory().size());
    }

    @Test
    void emptyCorruptedOrWrongTypeSnapshotDoesNotCrashStartup(@TempDir Path tempDir) throws Exception {
        SqlStorageRepository repository = new SqlStorageRepository();

        // Trường hợp 1: File rỗng 0 byte
        Path emptyPath = tempDir.resolve("empty.db");
        Files.createFile(emptyPath);
        AccountService fromEmpty = new AccountService(repository, emptyPath.toString());
        assertTrue(fromEmpty.login(new LoginDTO("admin", "admin123")).success());

        // Trường hợp 2: File bị hỏng (byte rác không phải header SQLite)
        Path corruptPath = tempDir.resolve("corrupt.db");
        Files.writeString(corruptPath, "corrupted-database-bytes");
        AccountService fromCorrupt = new AccountService(repository, corruptPath.toString());
        assertTrue(fromCorrupt.login(new LoginDTO("admin", "admin123")).success());
        assertTrue(fromCorrupt.register(new RegisterRequestDTO(
                "recover_user", "r@test.com", "pass123", "BIDDER")).success());

        // Trường hợp 3: File chứa dữ liệu văn bản không đúng cấu trúc SQLite (> 16 bytes)
        Path wrongFormatPath = tempDir.resolve("wrong_format.db");
        Files.writeString(wrongFormatPath, "day-la-noi-dung-khong-phai-sqlite-database-hop-le");
        AccountService fromWrongFormat = new AccountService(repository, wrongFormatPath.toString());
        assertTrue(fromWrongFormat.login(new LoginDTO("admin", "admin123")).success());
    }

    @Test
    void restoredAccountsPreserveLockedStateAndContinueUniqueIdSequence(@TempDir Path tempDir) {
        String storagePath = tempDir.resolve("sequence.db").toString();
        SqlStorageRepository repository = new SqlStorageRepository();

        // Đăng ký 2 Bidder ở phiên chạy 1 rồi khóa bidder_one trước khi tắt
        AccountService service1 = new AccountService(repository, storagePath);
        assertTrue(service1.register(new RegisterRequestDTO(
                "bidder_one", "b1@test.com", "pass123", "BIDDER")).success());
        assertTrue(service1.register(new RegisterRequestDTO(
                "bidder_two", "b2@test.com", "pass123", "BIDDER")).success());
        String id1 = service1.findByUsername("bidder_one").orElseThrow().getId();
        String id2 = service1.findByUsername("bidder_two").orElseThrow().getId();
        assertTrue(service1.lockUser("bidder_one"));

        // Khởi tạo phiên chạy 2 từ cùng DB: kiểm tra trạng thái khóa còn nguyên và ID mới không bị trùng
        AccountService service2 = new AccountService(repository, storagePath);
        assertFalse(service2.login(new LoginDTO("bidder_one", "pass123")).success());

        LoginResultDTO login2 = service2.login(new LoginDTO("bidder_two", "pass123"));
        assertTrue(login2.success());
        assertEquals(id2, login2.userId());

        assertTrue(service2.register(new RegisterRequestDTO(
                "bidder_three", "b3@test.com", "pass123", "BIDDER")).success());
        String id3 = service2.findByUsername("bidder_three").orElseThrow().getId();
        assertNotEquals(id1, id3);
        assertNotEquals(id2, id3);
    }

    @Test
    void customOnStateChangedCallbackIsInvokedOnMutations(@TempDir Path tempDir) {
        // Kiểm tra khi ServerLauncher gắn callback tổng hợp thì mọi thao tác thay đổi tài khoản đều gọi callback này
        String storagePath = tempDir.resolve("delegated.db").toString();
        SqlStorageRepository repository = new SqlStorageRepository();
        AtomicInteger callbackCount = new AtomicInteger(0);

        AccountService service = new AccountService(repository, storagePath, callbackCount::incrementAndGet);
        assertTrue(service.register(new RegisterRequestDTO(
                "cb_user", "cb@test.com", "pass123", "SELLER")).success());
        assertTrue(service.lockUser("cb_user"));
        assertTrue(service.unlockUser("cb_user"));

        assertEquals(3, callbackCount.get());
        // Vì callback đã tiếp quản việc ghi, AccountService không tự ghi đè trực tiếp xuống file
        assertFalse(Files.exists(Path.of(storagePath)));
    }

    @Test
    void lockedUserCannotLoginUntilUnlocked() {
        AccountService service = new AccountService();

        service.register(new RegisterRequestDTO("lock_target", "t@test.com", "pass123", "BIDDER"));

        assertTrue(service.lockUser("lock_target"));
        LoginResultDTO failedLogin = service.login(new LoginDTO("lock_target", "pass123"));
        assertFalse(failedLogin.success());
        assertEquals("Tài khoản của bạn đã bị khóa bởi quản trị viên.", failedLogin.message());

        assertTrue(service.unlockUser("lock_target"));
        LoginResultDTO successLogin = service.login(new LoginDTO("lock_target", "pass123"));
        assertTrue(successLogin.success());

        assertFalse(service.lockUser("nonexistent"));
        assertFalse(service.lockUser(null));
        assertFalse(service.unlockUser(null));
    }
}
