package com.auction.app.server.network;

import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;
import com.auction.app.common.model.user.User;
import com.auction.app.server.service.AccountService;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;

/**
 * Điều phối xử lý các thông điệp tài khoản (LOGIN, REGISTER, USER_LOCK, USER_UNLOCK).
 */
public class AccountHandler {

    private static final System.Logger LOGGER = System.getLogger(AccountHandler.class.getName());
    private final AccountService accountService;

    public AccountHandler(AccountService accountService) {
        this.accountService = Objects.requireNonNull(accountService, "accountService");
    }

    /**
     * Tra cứu người dùng theo userId từ nguồn tài khoản thống nhất ({@link AccountService}).
     *
     * @param userId mã định danh người dùng cần tra cứu
     * @return {@link Optional} chứa đối tượng {@link User} nếu tìm thấy
     */
    public Optional<User> findUserById(String userId) {
        return accountService.findById(userId);
    }

    /**
     * Xử lý thông điệp liên quan đến tài khoản và trả về phản hồi tương ứng cho client.
     */
    public NetworkMessage handle(NetworkMessage message) {
        if (message == null) {
            return new NetworkMessage(NetworkMessage.ERROR, "Message không được để trống.");
        }
        return switch (message.getType()) {
            case NetworkMessage.LOGIN -> handleLogin(message);
            case NetworkMessage.REGISTER -> handleRegister(message);
            case NetworkMessage.USER_LIST -> handleListUsers(message);
            case NetworkMessage.USER_LOCK -> handleLockUser(message, null);
            case NetworkMessage.USER_UNLOCK -> handleUnlockUser(message, null);
            default -> new NetworkMessage(
                    NetworkMessage.ERROR, "Loại thông điệp tài khoản không hỗ trợ: " + message.getType());
        };
    }

    public NetworkMessage handleAdminRequest(NetworkMessage message, String adminId) {
        if (message == null) {
            return new NetworkMessage(NetworkMessage.ERROR, "Message không được để trống.");
        }
        return switch (message.getType()) {
            case NetworkMessage.USER_LIST -> handleListUsers(message);
            case NetworkMessage.USER_LOCK -> handleLockUser(message, adminId);
            case NetworkMessage.USER_UNLOCK -> handleUnlockUser(message, adminId);
            default -> handle(message);
        };
    }

    // Xử lý yêu cầu lấy danh sách tài khoản cho Admin: chuẩn hóa từ khóa "REQUEST" về rỗng để lấy tất cả.
    private NetworkMessage handleListUsers(NetworkMessage message) {
        String raw = message.getPayload() instanceof String kw ? kw.trim() : "";
        String keyword = "REQUEST".equalsIgnoreCase(raw) ? "" : raw;
        ArrayList<UserSummaryDTO> users = new ArrayList<>(
                accountService.searchUsersForAdmin(keyword, null).stream()
                        .map(u -> new UserSummaryDTO(
                                u.getId(),
                                u.getUsername(),
                                u.getEmail(),
                                u.getRole(),
                                u.isActive()))
                        .toList());
        return new NetworkMessage(NetworkMessage.USER_LIST_RESULT, users);
    }

    // Xử lý yêu cầu khóa tài khoản từ quản trị viên (hỗ trợ cả userId từ UI lẫn username) và bắt lỗi lưu trữ.
    private NetworkMessage handleLockUser(NetworkMessage message, String adminId) {
        if (!(message.getPayload() instanceof String target) || target.isBlank()) {
            return new NetworkMessage(NetworkMessage.ERROR, "Thông tin tài khoản không hợp lệ.");
        }
        String trimmed = target.trim();
        try {
            // Ưu tiên tìm theo userId trước để chặn khóa tài khoản Admin; nếu không có thì thử theo username.
            Optional<User> byId = accountService.findById(trimmed);
            if (byId.isPresent()) {
                boolean success = accountService.setUserActiveById(adminId, trimmed, false);
                return new NetworkMessage(
                        NetworkMessage.USER_LOCK_RESULT,
                        new RegisterResultDTO(success, success
                                ? "Đã khóa tài khoản " + byId.get().getUsername() + " thành công."
                                : "Không thể khóa tài khoản quản trị viên."));
            }
            boolean success = accountService.lockUser(trimmed);
            return new NetworkMessage(
                    NetworkMessage.USER_LOCK_RESULT,
                    new RegisterResultDTO(success, success
                            ? "Đã khóa tài khoản " + trimmed + " thành công."
                            : "Không tìm thấy tài khoản: " + trimmed));
        } catch (UncheckedIOException exception) {
            LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu trạng thái tài khoản.", exception);
            return new NetworkMessage(
                    NetworkMessage.USER_LOCK_RESULT,
                    new RegisterResultDTO(false, "Không thể lưu trạng thái tài khoản. Vui lòng thử lại."));
        }
    }

    // Xử lý yêu cầu mở khóa tài khoản từ quản trị viên (hỗ trợ cả userId lẫn username) và bắt lỗi lưu trữ.
    private NetworkMessage handleUnlockUser(NetworkMessage message, String adminId) {
        if (!(message.getPayload() instanceof String target) || target.isBlank()) {
            return new NetworkMessage(NetworkMessage.ERROR, "Thông tin tài khoản không hợp lệ.");
        }
        String trimmed = target.trim();
        try {
            // Ưu tiên tìm theo userId trước; nếu không khớp ID thì mở khóa theo username.
            Optional<User> byId = accountService.findById(trimmed);
            if (byId.isPresent()) {
                boolean success = accountService.setUserActiveById(adminId, trimmed, true);
                return new NetworkMessage(
                        NetworkMessage.USER_UNLOCK_RESULT,
                        new RegisterResultDTO(success, success
                                ? "Đã mở khóa tài khoản " + byId.get().getUsername() + " thành công."
                                : "Không thể thao tác với tài khoản quản trị viên."));
            }
            boolean success = accountService.unlockUser(trimmed);
            return new NetworkMessage(
                    NetworkMessage.USER_UNLOCK_RESULT,
                    new RegisterResultDTO(success, success
                            ? "Đã mở khóa tài khoản " + trimmed + " thành công."
                            : "Không tìm thấy tài khoản: " + trimmed));
        } catch (UncheckedIOException exception) {
            LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu trạng thái tài khoản.", exception);
            return new NetworkMessage(
                    NetworkMessage.USER_UNLOCK_RESULT,
                    new RegisterResultDTO(false, "Không thể lưu trạng thái tài khoản. Vui lòng thử lại."));
        }
    }

    // Xử lý yêu cầu đăng nhập: kiểm tra đúng kiểu LoginDTO rồi ủy quyền cho AccountService
    private NetworkMessage handleLogin(NetworkMessage message) {
        if (!(message.getPayload() instanceof LoginDTO loginDTO)) {
            return new NetworkMessage(NetworkMessage.ERROR, "Payload LOGIN không hợp lệ.");
        }
        LoginResultDTO result = accountService.login(loginDTO);
        return new NetworkMessage(NetworkMessage.LOGIN_RESULT, result);
    }

    // Xử lý yêu cầu đăng ký: kiểm tra đúng kiểu RegisterRequestDTO rồi ủy quyền cho AccountService
    private NetworkMessage handleRegister(NetworkMessage message) {
        if (!(message.getPayload() instanceof RegisterRequestDTO registerDTO)) {
            return new NetworkMessage(NetworkMessage.ERROR, "Payload REGISTER không hợp lệ.");
        }
        RegisterResultDTO result = accountService.register(registerDTO);
        return new NetworkMessage(NetworkMessage.REGISTER_RESULT, result);
    }
}
