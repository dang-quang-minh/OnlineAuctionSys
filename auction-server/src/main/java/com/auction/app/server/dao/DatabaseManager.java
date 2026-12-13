package com.auction.app.server.dao;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseManager {

    private final String jdbcUrl;

    /**
     * Khởi tạo trình quản lý cơ sở dữ liệu SQLite tại đường dẫn chỉ định.
     * Tự động tạo thư mục cha nếu chưa tồn tại và khởi tạo cấu trúc các bảng dữ liệu.
     *
     * @param dbFilePath đường dẫn tới tệp cơ sở dữ liệu SQLite (ví dụ: data/auction.db)
     */
    public DatabaseManager(String dbFilePath) {
        ensureParentDirectory(dbFilePath);
        this.jdbcUrl = "jdbc:sqlite:" + dbFilePath;
        initializeSchema();
    }

    // Đảm bảo thư mục cha chứa file database đã tồn tại trước khi SQLite mở kết nối
    private void ensureParentDirectory(String dbFilePath) {
        try {
            Path path = Path.of(dbFilePath).toAbsolutePath();
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
        } catch (Exception e) {
            throw new IllegalStateException("Không thể tạo thư mục lưu database: " + dbFilePath, e);
        }
    }

    /**
     * Mở một kết nối mới tới cơ sở dữ liệu SQLite và kích hoạt ràng buộc khóa ngoại.
     *
     * @return đối tượng {@link Connection} đã sẵn sàng thực thi truy vấn SQL
     * @throws SQLException nếu không thể kết nối tới tệp cơ sở dữ liệu
     */
    public Connection getConnection() throws SQLException {
        //Tạo một phiên kết nối trực tiếp tới tệp SQLite theo chuỗi jdbcUrl đã cấu hình
        Connection conn = DriverManager.getConnection(jdbcUrl);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON;");
        }
        return conn;
    }

    // Khởi tạo cấu trúc 4 bảng dữ liệu (users, products, auctions, bids) nếu chưa tồn tại
    private void initializeSchema() {
        String usersSql = """
                CREATE TABLE IF NOT EXISTS users (
                    id TEXT PRIMARY KEY,
                    username TEXT UNIQUE NOT NULL,
                    password TEXT NOT NULL,
                    email TEXT NOT NULL,
                    role TEXT NOT NULL,
                    active INTEGER NOT NULL DEFAULT 1
                );
                """;
        String productsSql = """
                CREATE TABLE IF NOT EXISTS products (
                    id TEXT PRIMARY KEY,
                    seller_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    starting_price REAL NOT NULL,
                    product_type TEXT NOT NULL,
                    artist TEXT,
                    origin TEXT,
                    manufacturing_year INTEGER
                );
                """;
        String auctionsSql = """
                CREATE TABLE IF NOT EXISTS auctions (
                    auction_id TEXT PRIMARY KEY,
                    product_id TEXT NOT NULL,
                    seller_id TEXT NOT NULL,
                    ends_at TEXT NOT NULL,
                    current_price REAL NOT NULL,
                    status TEXT NOT NULL,
                    follower_ids TEXT
                );
                """;
        String bidsSql = """
                CREATE TABLE IF NOT EXISTS bids (
                    bid_id TEXT PRIMARY KEY,
                    auction_id TEXT NOT NULL,
                    bidder_id TEXT NOT NULL,
                    amount REAL NOT NULL,
                    bid_time TEXT NOT NULL,
                    FOREIGN KEY (auction_id) REFERENCES auctions(auction_id) ON DELETE CASCADE
                );
                """;

        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(usersSql);
            stmt.execute(productsSql);
            stmt.execute(auctionsSql);
            stmt.execute(bidsSql);
        } catch (SQLException e) {
            throw new IllegalStateException("Không thể khởi tạo cơ sở dữ liệu SQLite", e);
        }
    }
}