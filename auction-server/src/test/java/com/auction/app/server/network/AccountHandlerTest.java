package com.auction.app.server.network;

import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.server.service.AccountService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử đơn vị cho {@link AccountHandler} (LOGIN, REGISTER, USER_LOCK, USER_UNLOCK và tra cứu user).
 */
class AccountHandlerTest {

    @Test
    void handleLoginReturnsLoginResult() {
        AccountService service = new AccountService();
        AccountHandler handler = new AccountHandler(service);

        NetworkMessage request = new NetworkMessage(
                NetworkMessage.LOGIN, new LoginDTO("admin", "admin123"));
        NetworkMessage response = handler.handle(request);

        assertNotNull(response);
        assertEquals(NetworkMessage.LOGIN_RESULT, response.getType());
        assertTrue(response.getPayload() instanceof LoginResultDTO);
        LoginResultDTO result = (LoginResultDTO) response.getPayload();
        assertTrue(result.success());
    }

    @Test
    void handleRegisterReturnsRegisterResult() {
        AccountService service = new AccountService();
        AccountHandler handler = new AccountHandler(service);

        NetworkMessage request = new NetworkMessage(
                NetworkMessage.REGISTER,
                new RegisterRequestDTO("handler_user", "h@test.com", "pass123", "BIDDER"));
        NetworkMessage response = handler.handle(request);

        assertNotNull(response);
        assertEquals(NetworkMessage.REGISTER_RESULT, response.getType());
        assertTrue(response.getPayload() instanceof RegisterResultDTO);
        RegisterResultDTO result = (RegisterResultDTO) response.getPayload();
        assertTrue(result.success());
    }

    @Test
    void handleLockAndUnlockUserReturnsExpectedResults() {
        // Tạo sẵn 1 tài khoản bidder để kiểm tra luồng khóa / mở khóa qua thông điệp mạng
        AccountService service = new AccountService();
        AccountHandler handler = new AccountHandler(service);
        service.register(new RegisterRequestDTO("target_user", "target@test.com", "pass123", "BIDDER"));

        // Khóa tài khoản hợp lệ -> trả USER_LOCK_RESULT(success=true) và đăng nhập sau đó phải thất bại
        NetworkMessage lockRes = handler.handleAdminRequest(
                new NetworkMessage(NetworkMessage.USER_LOCK, "target_user"),
                "admin-1");
        assertEquals(NetworkMessage.USER_LOCK_RESULT, lockRes.getType());
        assertTrue(((RegisterResultDTO) lockRes.getPayload()).success());
        assertFalse(service.login(new LoginDTO("target_user", "pass123")).success());

        // Mở khóa tài khoản hợp lệ -> trả USER_UNLOCK_RESULT(success=true) và đăng nhập lại thành công
        NetworkMessage unlockRes = handler.handleAdminRequest(
                new NetworkMessage(NetworkMessage.USER_UNLOCK, "target_user"),
                "admin-1");
        assertEquals(NetworkMessage.USER_UNLOCK_RESULT, unlockRes.getType());
        assertTrue(((RegisterResultDTO) unlockRes.getPayload()).success());
        assertTrue(service.login(new LoginDTO("target_user", "pass123")).success());

        // Thử khóa/mở khóa tài khoản không tồn tại -> trả success=false
        NetworkMessage missingLock = handler.handleAdminRequest(
                new NetworkMessage(NetworkMessage.USER_LOCK, "no_such_user"),
                "admin-1");
        assertEquals(NetworkMessage.USER_LOCK_RESULT, missingLock.getType());
        assertFalse(((RegisterResultDTO) missingLock.getPayload()).success());

        NetworkMessage missingUnlock = handler.handleAdminRequest(
                new NetworkMessage(NetworkMessage.USER_UNLOCK, "no_such_user"),
                "admin-1");
        assertEquals(NetworkMessage.USER_UNLOCK_RESULT, missingUnlock.getType());
        assertFalse(((RegisterResultDTO) missingUnlock.getPayload()).success());

        // Payload sai kiểu hoặc chuỗi trắng -> trả ERROR
        assertEquals(NetworkMessage.ERROR,
                handler.handle(new NetworkMessage(NetworkMessage.USER_LOCK, "   ")).getType());
        assertEquals(NetworkMessage.ERROR,
                handler.handle(new NetworkMessage(NetworkMessage.USER_UNLOCK, 12345)).getType());
    }

    @Test
    void findUserByIdDelegatesToAccountService() {
        AccountService service = new AccountService();
        AccountHandler handler = new AccountHandler(service);

        assertTrue(handler.findUserById("admin-001").isPresent());
        assertEquals("admin", handler.findUserById("admin-001").orElseThrow().getUsername());
        assertTrue(handler.findUserById("missing-id").isEmpty());
        assertTrue(handler.findUserById(null).isEmpty());
    }

    @Test
    void handleInvalidPayloadOrTypeReturnsError() {
        AccountService service = new AccountService();
        AccountHandler handler = new AccountHandler(service);

        NetworkMessage badLogin = new NetworkMessage(NetworkMessage.LOGIN, "not-a-dto");
        assertEquals(NetworkMessage.ERROR, handler.handle(badLogin).getType());

        NetworkMessage badRegister = new NetworkMessage(NetworkMessage.REGISTER, "not-a-dto");
        assertEquals(NetworkMessage.ERROR, handler.handle(badRegister).getType());

        NetworkMessage unknown = new NetworkMessage("UNKNOWN_TYPE", "payload");
        assertEquals(NetworkMessage.ERROR, handler.handle(unknown).getType());

        assertEquals(NetworkMessage.ERROR, handler.handle(null).getType());
    }
}
