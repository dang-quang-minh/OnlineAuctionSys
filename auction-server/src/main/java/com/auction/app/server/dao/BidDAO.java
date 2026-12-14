package com.auction.app.server.dao;

import com.auction.app.common.model.Bid;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class BidDAO {

    /**
     * Đồng bộ lại toàn bộ lịch sử đặt giá của một phiên đấu giá trong bảng {@code bids}.
     * Xóa các bản ghi đặt giá cũ của phiên và chèn lại danh sách mới theo lô trong cùng một giao dịch.
     *
     * @param conn      kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param auctionId mã định danh của phiên đấu giá cần cập nhật lịch sử đặt giá
     * @param bids      danh sách các lượt đặt giá {@link Bid} hiện tại của phiên
     * @throws SQLException nếu có lỗi xảy ra trong quá trình xóa hoặc chèn dữ liệu
     */
    public void replaceBidsForAuction(Connection conn, String auctionId, List<Bid> bids) throws SQLException {
        // Câu lệnh SQL xóa toàn bộ lịch sử đặt giá cũ của phiên đấu giá hiện tại
        String deleteSql = "DELETE FROM bids WHERE auction_id = ?";
        try (PreparedStatement deletePs = conn.prepareStatement(deleteSql)) {
            // Gán mã phiên đấu giá vào tham số điều kiện WHERE
            deletePs.setString(1, auctionId);
            // Thực thi lệnh xóa các bản ghi đặt giá cũ của phiên này
            deletePs.executeUpdate();
        }

        if (bids == null || bids.isEmpty()) {
            return;
        }

        // Câu lệnh SQL chèn bản ghi lượt đặt giá mới vào bảng bids
        String insertSql = """
                INSERT INTO bids (bid_id, auction_id, bidder_id, amount, bid_time)
                VALUES (?, ?, ?, ?, ?)
                """;
        try (PreparedStatement insertPs = conn.prepareStatement(insertSql)) {
            for (Bid bid : bids) {
                // Gán mã lượt đặt giá (khóa chính)
                insertPs.setString(1, bid.getBidId());

                // Gán mã phiên đấu giá (khóa ngoại trỏ tới bảng auctions)
                insertPs.setString(2, auctionId);

                // Gán mã người đặt giá (khóa ngoại trỏ tới bảng users)
                insertPs.setString(3, bid.getBidderId());

                // Gán số tiền đặt giá
                insertPs.setDouble(4, bid.getAmount());

                // Chuyển thời điểm đặt giá (Instant) sang chuỗi ISO-8601 để lưu vào SQLite
                insertPs.setString(5, bid.getBidTime().toString());

                // Đưa câu lệnh hiện tại vào lô thực thi (batch)
                insertPs.addBatch();
            }
            insertPs.executeBatch();
        }
    }

    /**
     * Truy vấn toàn bộ lịch sử đặt giá của một phiên đấu giá theo thứ tự thời gian tăng dần.
     *
     * @param conn      kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param auctionId mã định danh của phiên đấu giá cần lấy lịch sử đặt giá
     * @return danh sách các đối tượng {@link Bid} của phiên, sắp xếp từ sớm nhất đến muộn nhất
     * @throws SQLException nếu có lỗi xảy ra trong quá trình truy vấn cơ sở dữ liệu
     */
    public List<Bid> findByAuctionId(Connection conn, String auctionId) throws SQLException {
        List<Bid> result = new ArrayList<>();
        // Câu lệnh SQL lấy lịch sử đặt giá của phiên theo thứ tự thời gian từ sớm nhất đến muộn nhất
        String sql = """
                SELECT bid_id, bidder_id, amount, bid_time
                FROM bids
                WHERE auction_id = ?
                ORDER BY bid_time ASC
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            // Gán mã phiên đấu giá cần tra cứu vào tham số điều kiện WHER
            ps.setString(1, auctionId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    // Đọc dữ liệu từng cột, chuyển chuỗi thời gian sang Instant và tạo đối tượng Bid thêm vào danh sách
                    result.add(new Bid(
                            rs.getString("bid_id"),
                            rs.getString("bidder_id"),
                            rs.getDouble("amount"),
                            Instant.parse(rs.getString("bid_time"))));
                }
            }
        }
        return result;
    }
}