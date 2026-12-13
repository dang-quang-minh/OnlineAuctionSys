package com.auction.app.server.dao;

import com.auction.app.common.model.Auction;
import com.auction.app.common.model.AuctionStatus;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class AuctionDAO {

    /**
     * Thêm mới hoặc cập nhật hàng loạt thông tin các phiên đấu giá vào bảng {@code auctions}.
     * Chuyển đổi các thuộc tính phức tạp như {@link java.time.Instant}, trạng thái phiên
     * và danh sách người theo dõi sang định dạng chuỗi chuẩn trước khi ghi theo lô.
     *
     * @param conn     kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param auctions bản đồ ánh xạ từ mã phiên đấu giá sang đối tượng {@link Auction}
     * @throws SQLException nếu có lỗi xảy ra trong quá trình thực thi truy vấn lô
     */
    public void upsertAll(Connection conn, Map<String, Auction> auctions) throws SQLException {
        // Câu lệnh SQL thêm mới phiên đấu giá, hoặc cập nhật thông tin nếu auction_id đã tồn tại (Upsert)
        String sql = """
                INSERT INTO auctions (
                    auction_id, product_id, seller_id, ends_at, current_price, status, follower_ids
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(auction_id) DO UPDATE SET
                    product_id = excluded.product_id,
                    seller_id = excluded.seller_id,
                    ends_at = excluded.ends_at,
                    current_price = excluded.current_price,
                    status = excluded.status,
                    follower_ids = excluded.follower_ids;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Auction auction : auctions.values()) {
                // Gán mã phiên đấu giá (khóa chính)
                ps.setString(1, auction.getAuctionId());

                // Gán mã sản phẩm đang đấu giá (khóa ngoại trỏ tới bảng products)
                ps.setString(2, auction.getProduct().getId());

                // Gán mã người bán tạo phiên (khóa ngoại trỏ tới bảng users)
                ps.setString(3, auction.getSeller().getId());

                // Chuyển thời điểm kết thúc phiên (Instant) sang chuỗi chuẩn ISO-8601
                ps.setString(4, auction.getEndsAt().toString());

                // Gán mức giá cao nhất hiện tại của phiên đấu giá
                ps.setDouble(5, auction.getCurrentPrice());

                // Chuyển trạng thái enum (OPEN, RUNNING, FINISHED, PAID, CANCELED) sang tên chuỗi
                ps.setString(6, auction.getStatus().name());

                // Nối tập hợp mã người theo dõi thành một chuỗi phân cách bằng dấu phẩy
                ps.setString(7, String.join(",", auction.getFollowerIds()));

                // Đưa lệnh hiện tại vào lô thực thi (batch)
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /**
     * Truy vấn toàn bộ danh sách phiên đấu giá từ bảng {@code auctions} và tái tạo lại
     * các đối tượng {@link Auction} cùng liên kết tới sản phẩm và người bán tương ứng.
     *
     * @param conn     kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param products bản đồ danh sách sản phẩm đã nạp trước để ánh xạ khóa ngoại {@code product_id}
     * @param users    bản đồ danh sách người dùng đã nạp trước để ánh xạ khóa ngoại {@code seller_id}
     * @return bản đồ ánh xạ từ mã phiên đấu giá sang đối tượng {@link Auction}
     * @throws SQLException nếu có lỗi xảy ra trong quá trình truy vấn cơ sở dữ liệu
     */
    public Map<String, Auction> findAll(
            Connection conn,
            Map<String, Product> products,
            Map<String, User> users) throws SQLException {
        Map<String, Auction> result = new LinkedHashMap<>();
        // Câu lệnh SQL truy vấn toàn bộ thông tin các phiên đấu giá từ bảng auctions
        String sql = """
                SELECT auction_id, product_id, seller_id, ends_at, current_price, status, follower_ids
                FROM auctions
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                // Đọc mã định danh phiên đấu giá
                String auctionId = rs.getString("auction_id");
                // Tra cứu đối tượng Product tương ứng từ bản đồ sản phẩm đã nạp trước đó
                Product product = products.get(rs.getString("product_id"));
                // Tra cứu đối tượng User tương ứng từ bản đồ người dùng đã nạp trước đó
                User rawSeller = users.get(rs.getString("seller_id"));
                if (product == null || !(rawSeller instanceof Seller seller)) {
                    continue;
                }

                // Chuyển chuỗi thời gian ISO-8601 từ cột ends_at thành đối tượng Instant
                Instant endsAt = Instant.parse(rs.getString("ends_at"));
                // Đọc mức giá cao nhất hiện tại của phiên đấu giá
                double currentPrice = rs.getDouble("current_price");
                // Chuyển tên chuỗi trạng thái thành hằng số enum AuctionStatus tương ứng
                AuctionStatus status = AuctionStatus.valueOf(rs.getString("status"));
                // Đọc chuỗi danh sách mã người theo dõi (phân cách bằng dấu phẩy)
                String followersRaw = rs.getString("follower_ids");
                Set<String> followers = (followersRaw == null || followersRaw.isBlank())
                        ? new HashSet<>()
                        : Arrays.stream(followersRaw.split(","))
                        .filter(s -> !s.isBlank())
                        .collect(Collectors.toSet());

                Auction auction = new Auction(auctionId, product, seller, Instant.now().plusSeconds(3600));
                auction.restoreFromPersistence(endsAt, currentPrice, status, List.of(), followers);
                result.put(auctionId, auction);
            }
        }
        return result;
    }
}