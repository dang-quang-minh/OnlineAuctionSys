package com.auction.app.server.service;

import com.auction.app.common.dto.LoginDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.dto.RegisterRequestDTO;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.model.user.Admin;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import com.auction.app.server.repository.AuctionDataSnapshot;
import com.auction.app.server.repository.StorageRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Dịch vụ quản lý tài khoản, xác thực và phân quyền người dùng.
 * Hỗ trợ lưu/khôi phục dữ liệu tài khoản bền vững và ghép callback lưu snapshot tổng hợp
 * cùng với sản phẩm và phiên đấu giá trong ServerLauncher.
 */
public class AccountService {

    private static final System.Logger LOGGER = System.getLogger(AccountService.class.getName());

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,20}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[a-zA-Z0-9_+&*-]+(?:\\.[a-zA-Z0-9_+&*-]+)*@(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,7}$");

    private final ConcurrentMap<String, User> usersById = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, User> usersByUsername = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, AtomicInteger> roleCounters = new ConcurrentHashMap<>();
    // Khi chạy trong server, dùng cùng khóa với các lần ghi snapshot tổng hợp.
    private final Object persistenceLock;
    private final StorageRepository storageRepository;
    private final String storagePath;
    // Callback lưu snapshot tổng hợp (users + products + auctions) do ServerLauncher gắn vào
    private volatile Runnable onStateChanged;

    // Constructor mặc định chạy thuần trên RAM (thường dùng cho Unit Test)
    public AccountService() {
        this(null, null, null);
    }

    // Constructor có gắn kho lưu trữ file độc lập (tự đọc khi khởi tạo và tự ghi gộp khi thay đổi)
    public AccountService(StorageRepository storageRepository, String storagePath) {
        this(storageRepository, storagePath, null);
    }

    // Constructor đầy đủ cho phép ServerLauncher truyền callback lưu snapshot tổng hợp cả 3 miền
    public AccountService(
            StorageRepository storageRepository,
            String storagePath,
            Runnable onStateChanged) {
        this(storageRepository, storagePath, onStateChanged, new Object());
        loadFromStorageIfAvailable();
    }

    /** Dùng snapshot đã nạp chung với phần khôi phục sản phẩm và phiên của server. */
    public AccountService(
            StorageRepository storageRepository,
            String storagePath,
            Object persistenceLock,
            AuctionDataSnapshot snapshot) {
        this(storageRepository, storagePath, null, persistenceLock);
        restoreUsers(snapshot);
    }

    private AccountService(
            StorageRepository storageRepository,
            String storagePath,
            Runnable onStateChanged,
            Object persistenceLock) {
        this.storageRepository = storageRepository;
        this.storagePath = storagePath;
        this.persistenceLock = Objects.requireNonNull(persistenceLock, "persistenceLock");
        this.onStateChanged = onStateChanged;
        seedDefaultAccounts();
    }

    /**
     * Gắn callback lưu snapshot tổng hợp sau khi khởi tạo.
     * Khi callback khác null, mọi thay đổi tài khoản sẽ ủy quyền cho callback lưu đủ
     * tài khoản + sản phẩm + phiên đấu giá trong cùng một file snapshot.
     *
     * @param onStateChanged hàm lưu trạng thái tổng hợp, hoặc null để quay về chế độ tự lưu gộp
     */
    public void setOnStateChanged(Runnable onStateChanged) {
        this.onStateChanged = onStateChanged;
    }

    // Khởi tạo tài khoản quản trị viên mặc định để hệ thống luôn có thể quản trị khi chạy lần đầu
    private void seedDefaultAccounts() {
        registerUserInternal(new Admin("admin-001", "admin", User.hashPassword("admin123"), "admin@auction.com"));
    }

    // Lưu đối tượng người dùng vào cả hai chỉ mục tra cứu (theo userId và theo username viết thường)
    private void registerUserInternal(User user) {
        usersById.put(user.getId(), user);
        usersByUsername.put(user.getUsername().toLowerCase(Locale.ROOT), user);
    }

    /**
     * Sinh mã định danh người dùng theo tiền tố vai trò (ví dụ: BID-1001, SEL-1001)
     * và tự động tiếp nối số thứ tự lớn nhất hiện có để tránh trùng lặp sau khi khởi động lại.
     *
     * @param role vai trò người dùng (BIDDER, SELLER, ADMIN)
     * @return chuỗi ID duy nhất theo định dạng PREFIX-XXXX
     */
    private String generateUserId(String role) {
        // Chọn tiền tố ID tương ứng với vai trò người dùng
        String prefix = switch (role == null ? "" : role.toUpperCase(Locale.ROOT)) {
            case "BIDDER" -> "BID";
            case "SELLER" -> "SEL";
            case "ADMIN" -> "ADM";
            default -> "USR";
        };

        // Khởi tạo bộ đếm tiếp nối từ mã số lớn nhất đang có trong bộ nhớ (kể cả user vừa khôi phục từ file)
        AtomicInteger counter = roleCounters.computeIfAbsent(prefix, p -> {
            int maxExisting = usersById.keySet().stream()
                    .filter(id -> id.startsWith(p + "-"))
                    .mapToInt(id -> {
                        try {
                            return Integer.parseInt(id.substring(p.length() + 1));
                        } catch (NumberFormatException e) {
                            return 1000;
                        }
                    })
                    .max()
                    .orElse(1000);
            return new AtomicInteger(Math.max(1000, maxExisting));
        });

        // Tăng dần bộ đếm cho tới khi tìm được mã chưa tồn tại
        String candidateId;
        do {
            candidateId = prefix + "-" + counter.incrementAndGet();
        } while (usersById.containsKey(candidateId));

        return candidateId;
    }

    /**
     * Xử lý đăng ký tài khoản mới (kiểm tra định dạng, chống trùng tên và lưu xuống file).
     */
    public RegisterResultDTO register(RegisterRequestDTO request) {
        // Kiểm tra yêu cầu không được null và chuẩn hóa các trường chuỗi đầu vào
        if (request == null) {
            return new RegisterResultDTO(false, "Yêu cầu đăng ký không được để trống.");
        }

        String username = request.username() != null ? request.username().trim() : "";
        String password = request.password() != null ? request.password() : "";
        String email = request.email() != null ? request.email().trim() : "";
        String roleStr = request.role() != null ? request.role().trim().toUpperCase(Locale.ROOT) : "";

        // Kiểm tra định dạng username, email, mật khẩu và vai trò hợp lệ
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            return new RegisterResultDTO(
                    false, "Tên đăng nhập phải từ 3-20 ký tự, chỉ gồm chữ cái, số và dấu gạch dưới (_).");
        }
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            return new RegisterResultDTO(
                    false, "Địa chỉ email không đúng định dạng (ví dụ: user@example.com).");
        }
        if (password.length() < 6 || password.contains(" ")) {
            return new RegisterResultDTO(
                    false, "Mật khẩu phải có ít nhất 6 ký tự và không chứa khoảng trắng.");
        }
        if (!"BIDDER".equals(roleStr) && !"SELLER".equals(roleStr)) {
            return new RegisterResultDTO(false, "Vai trò không hợp lệ. Chỉ chấp nhận BIDDER hoặc SELLER.");
        }

        String lookupKey = username.toLowerCase(Locale.ROOT);
        synchronized (persistenceLock) {
            if (usersByUsername.containsKey(lookupKey)) {
                return new RegisterResultDTO(false, "Tên đăng nhập đã tồn tại.");
            }

            String userId = generateUserId(roleStr);
            String hashedPassword = User.hashPassword(password);
            User newUser = "SELLER".equals(roleStr)
                    ? new Seller(userId, username, hashedPassword, email)
                    : new Bidder(userId, username, hashedPassword, email);
            registerUserInternal(newUser);
            try {
                persistState();
                return new RegisterResultDTO(true, "Đăng ký thành công.");
            } catch (RuntimeException exception) {
                usersById.remove(userId, newUser);
                usersByUsername.remove(lookupKey, newUser);
                if (!(exception instanceof UncheckedIOException)) {
                    throw exception;
                }
                LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu tài khoản mới.", exception);
                return new RegisterResultDTO(false, "Không thể lưu tài khoản. Vui lòng thử lại.");
            }
        }
    }

    /**
     * Xử lý đăng nhập và trả kết quả kèm thông tin định danh & vai trò.
     */
    public LoginResultDTO login(LoginDTO request) {
        // Kiểm tra dữ liệu đầu vào không rỗng
        if (request == null) {
            return new LoginResultDTO(false, "Yêu cầu đăng nhập không được để trống.", null, null);
        }

        String username = request.username() != null ? request.username().trim() : "";
        String password = request.password() != null ? request.password() : "";

        if (username.isBlank() || password.isBlank()) {
            return new LoginResultDTO(false, "Tên đăng nhập và mật khẩu không được để trống.", null, null);
        }

        synchronized (persistenceLock) {
            User user = usersByUsername.get(username.toLowerCase(Locale.ROOT));
            if (user == null || !user.authenticate(password)) {
                return new LoginResultDTO(false, "Tên đăng nhập hoặc mật khẩu không chính xác.", null, null);
            }

            if (!user.isActive()) {
                return new LoginResultDTO(false, "Tài khoản của bạn đã bị khóa bởi quản trị viên.", null, null);
            }
            return new LoginResultDTO(true, "Đăng nhập thành công.", user.getId(), user.getRole());
        }
    }

    /**
     * Khóa tài khoản người dùng bởi quản trị viên và lưu lại trạng thái.
     */
    public boolean lockUser(String username) {
        return setUserActive(username, false);
    }

    /**
     * Mở khóa tài khoản người dùng và lưu lại trạng thái.
     */
    public boolean unlockUser(String username) {
        return setUserActive(username, true);
    }

    private boolean setUserActive(String username, boolean active) {
        if (username == null || username.isBlank()) {
            return false;
        }
        synchronized (persistenceLock) {
            User user = usersByUsername.get(username.trim().toLowerCase(Locale.ROOT));
            if (user == null) {
                return false;
            }
            boolean wasActive = user.isActive();
            user.setActive(active);
            try {
                persistState();
                return true;
            } catch (RuntimeException exception) {
                user.setActive(wasActive);
                throw exception;
            }
        }
    }

    public Optional<User> findById(String userId) {
        if (userId == null) {
            return Optional.empty();
        }
        synchronized (persistenceLock) {
            return Optional.ofNullable(usersById.get(userId));
        }
    }

    public Optional<User> findByUsername(String username) {
        if (username == null) {
            return Optional.empty();
        }
        synchronized (persistenceLock) {
            return Optional.ofNullable(usersByUsername.get(username.trim().toLowerCase(Locale.ROOT)));
        }
    }

    public Map<String, User> getAllUsers() {
        synchronized (persistenceLock) {
            return new HashMap<>(usersById);
        }
    }

    public void save() {
        synchronized (persistenceLock) {
            persistState();
        }
    }

    public void load() {
        loadFromStorageIfAvailable();
    }

    // Lưu thay đổi tài khoản: ưu tiên gọi callback tổng hợp của ServerLauncher;
    // nếu chạy độc lập thì đọc lại sản phẩm & phiên hiện có trong file trước khi ghi để không bị ghi đè mất dữ liệu
    private void persistState() {
        Runnable callback = this.onStateChanged;
        if (callback != null) {
            callback.run();
            return;
        }
        if (storageRepository == null || storagePath == null || storagePath.isBlank()) {
            return;
        }

        try {
            AuctionDataSnapshot snapshot = loadSnapshotQuietly();
            if (snapshot == null) {
                snapshot = new AuctionDataSnapshot();
            }
            snapshot.setUsers(usersById);
            storageRepository.save(storagePath, snapshot);
        } catch (IOException exception) {
            throw new UncheckedIOException("Không thể lưu dữ liệu tài khoản.", exception);
        }
    }

    // Khôi phục danh sách tài khoản từ file snapshot nếu tồn tại và hợp lệ;
    // nếu file rỗng hoặc hỏng thì ghi log cảnh báo và vẫn giữ tài khoản admin mặc định để server không bị sập
    private void loadFromStorageIfAvailable() {
        if (storageRepository == null || storagePath == null || storagePath.isBlank()) {
            return;
        }

        synchronized (persistenceLock) {
            restoreUsers(loadSnapshotQuietly());
        }
    }

    private void restoreUsers(AuctionDataSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        for (User user : snapshot.getUsers().values()) {
            if (user == null || user.getId() == null || user.getUsername() == null) {
                continue;
            }
            if ("admin".equalsIgnoreCase(user.getUsername())) {
                user.setActive(true);
            }
            registerUserInternal(user);
        }
        roleCounters.clear();
    }

    // Tiện ích đọc file snapshot an toàn: tự xử lý lỗi I/O, thiếu lớp hoặc sai kiểu đối tượng
    private AuctionDataSnapshot loadSnapshotQuietly() {
        try {
            Object loaded = storageRepository.load(storagePath);
            if (loaded == null) {
                return null;
            }
            if (loaded instanceof AuctionDataSnapshot snapshot) {
                return snapshot;
            }
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "File snapshot không đúng định dạng AuctionDataSnapshot: " + storagePath);
            return null;
        } catch (IOException | ClassNotFoundException | ClassCastException e) {
            LOGGER.log(System.Logger.Level.WARNING, "Không thể tải dữ liệu tài khoản từ file.", e);
            return null;
        }
    }

    /**
     * Tìm kiếm và lọc danh sách người dùng phục vụ chức năng quản trị hệ thống.
     * Hỗ trợ lọc theo trạng thái hoạt động và tìm kiếm không phân biệt hoa thường
     * trên các trường mã người dùng, tên đăng nhập và địa chỉ email.
     *
     * @param keyword      từ khóa tìm kiếm (có thể {@code null} hoặc rỗng để lấy tất cả)
     * @param activeFilter bộ lọc trạng thái hoạt động ({@code true}: đang hoạt động,
     *                     {@code false}: đã khóa, {@code null}: tất cả trạng thái)
     * @return danh sách các đối tượng {@link User} thỏa mãn điều kiện, sắp xếp tăng dần theo mã người dùng
     */
    public java.util.List<User> searchUsersForAdmin(String keyword, Boolean activeFilter) {
        // Chuẩn hóa từ khóa về chữ thường và loại bỏ khoảng trắng thừa ở hai đầu
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);

        // Duyệt qua toàn bộ người dùng trong bộ nhớ và áp dụng chuỗi bộ lọc Stream
        return usersById.values().stream()
                // Lọc theo trạng thái kích hoạt nếu có chỉ định activeFilter
                .filter(u -> activeFilter == null || u.isActive() == activeFilter)
                // Lọc theo từ khóa khớp với ID, tên đăng nhập hoặc email (bỏ qua nếu từ khóa rỗng)
                .filter(u -> kw.isEmpty()
                        || u.getId().toLowerCase(Locale.ROOT).contains(kw)
                        || u.getUsername().toLowerCase(Locale.ROOT).contains(kw)
                        || u.getEmail().toLowerCase(Locale.ROOT).contains(kw))
                // Sắp xếp danh sách kết quả tăng dần theo mã định danh người dùng
                .sorted(java.util.Comparator.comparing(User::getId))
                // Thu thập kết quả thành danh sách bất biến
                .toList();
    }

    /**
     * Thay đổi trạng thái kích hoạt (mở khóa hoặc vô hiệu hóa) của một tài khoản người dùng.
     * Ngăn chặn quản trị viên tự khóa chính mình hoặc thay đổi trạng thái của tài khoản quản trị khác.
     *
     * @param adminId      mã định danh của quản trị viên đang thực hiện thao tác
     * @param targetUserId mã định danh của tài khoản người dùng mục tiêu
     * @param active       trạng thái mới cần thiết lập ({@code true} để kích hoạt, {@code false} để khóa)
     * @return {@code true} nếu cập nhật và lưu trạng thái thành công; {@code false} nếu không hợp lệ
     */
    public boolean setUserActiveById(String adminId, String targetUserId, boolean active) {
        // Từ chối thao tác nếu mã mục tiêu rỗng hoặc quản trị viên đang tự tác động lên chính mình
        if (targetUserId == null || targetUserId.equals(adminId)) {
            return false;
        }

        // Đồng bộ trên persistenceLock và hoàn tác trạng thái active nếu lưu xuống SQLite thất bại.
        synchronized (persistenceLock) {
            User target = usersById.get(targetUserId);
            if (target == null || target.isAdmin()) {
                return false;
            }
            boolean wasActive = target.isActive();
            target.setActive(active);
            try {
                persistState();
                return true;
            } catch (RuntimeException exception) {
                target.setActive(wasActive);
                throw exception;
            }
        }
    }
}
