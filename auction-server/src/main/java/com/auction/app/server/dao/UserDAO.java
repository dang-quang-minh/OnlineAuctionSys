package com.auction.app.server.dao;

import com.auction.app.common.model.user.Admin;
import com.auction.app.common.model.user.Bidder;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public class UserDAO {

    /**
     * Thêm mới hoặc cập nhật hàng loạt thông tin người dùng vào bảng {@code users}.
     * Nếu {@code id} đã tồn tại, bản ghi sẽ được cập nhật theo dữ liệu mới nhất.
     *
     * @param conn  kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param users bản đồ ánh xạ từ mã người dùng sang đối tượng {@link User}
     * @throws SQLException nếu có lỗi xảy ra trong quá trình thực thi truy vấn lô
     */
    public void upsertAll(Connection conn, Map<String, User> users) throws SQLException {
        String sql = """
                INSERT INTO users (id, username, password, email, role, active)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    username = excluded.username,
                    password = excluded.password,
                    email = excluded.email,
                    role = excluded.role,
                    active = excluded.active;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (User user : users.values()) {
                ps.setString(1, user.getId());
                ps.setString(2, user.getUsername());
                ps.setString(3, user.getPassword());
                ps.setString(4, user.getEmail());
                ps.setString(5, user.getRole());
                ps.setInt(6, user.isActive() ? 1 : 0);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /**
     * Truy vấn toàn bộ danh sách người dùng từ bảng {@code users} và ánh xạ thành các đối tượng {@link User}.
     * Tự động khởi tạo đúng lớp con ({@link Admin}, {@link Seller}, {@link Bidder}) dựa theo vai trò
     * và khôi phục trạng thái hoạt động của từng tài khoản.
     *
     * @param conn kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @return bản đồ ánh xạ từ mã người dùng sang đối tượng {@link User}
     * @throws SQLException nếu có lỗi xảy ra khi truy vấn cơ sở dữ liệu
     */
    public Map<String, User> findAll(Connection conn) throws SQLException {
        Map<String, User> result = new LinkedHashMap<>();
        //Lấy toàn bộ bản ghi người dùng hiện có trong cơ sở dữ liệu.
        String sql = "SELECT id, username, password, email, role, active FROM users";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString("id");
                String username = rs.getString("username");
                String password = rs.getString("password");
                String email = rs.getString("email");
                String role = rs.getString("role");
                boolean active = rs.getInt("active") == 1;

                User user = switch (role.toUpperCase(Locale.ROOT)) {
                    case "ADMIN" -> new Admin(id, username, password, email);
                    case "SELLER" -> new Seller(id, username, password, email);
                    default -> new Bidder(id, username, password, email);
                };
                user.setActive(active);
                result.put(id, user);
            }
        }
        return result;
    }
}