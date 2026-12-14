package com.auction.app.server.repository;


import com.auction.app.common.model.Auction;
import com.auction.app.common.model.Bid;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.User;
import com.auction.app.server.dao.AuctionDAO;
import com.auction.app.server.dao.BidDAO;
import com.auction.app.server.dao.DatabaseManager;
import com.auction.app.server.dao.ProductDAO;
import com.auction.app.server.dao.UserDAO;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SqlStorageRepository implements StorageRepository {

    private final Map<String, DatabaseManager> managers = new ConcurrentHashMap<>();
    private final UserDAO userDAO = new UserDAO();
    private final ProductDAO productDAO = new ProductDAO();
    private final AuctionDAO auctionDAO = new AuctionDAO();
    private final BidDAO bidDAO = new BidDAO();

    // Lấy DatabaseManager từ bộ nhớ đệm theo đường dẫn tệp, hoặc khởi tạo mới nếu chưa tồn tại
    private DatabaseManager getManager(String dbFilePath) {
        return managers.computeIfAbsent(dbFilePath, pathStr -> {
            Path path = Path.of(pathStr);
            if (Files.exists(path) && !isValidSqliteFile(path)) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Bỏ qua nếu không thể xóa, DatabaseManager sẽ báo lỗi cụ thể
                }
            }
            return new DatabaseManager(pathStr);
        });
    }

    private static boolean isValidSqliteFile(Path path) {
        try {
            if (Files.size(path) < 16) {
                return false;
            }
            byte[] header = new byte[16];
            try (InputStream in = Files.newInputStream(path)) {
                if (in.read(header) < 16) {
                    return false;
                }
            }
            return "SQLite format 3\0".equals(new String(header, StandardCharsets.US_ASCII));
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public <T extends Serializable> void save(String filePath, T data) throws IOException {
        // Kiểm tra kiểu dữ liệu đầu vào.
        if (!(data instanceof AuctionDataSnapshot snapshot)) {
            throw new IOException("Dữ liệu lưu trữ phải là AuctionDataSnapshot.");
        }

        DatabaseManager manager = getManager(filePath);
        try (Connection conn = manager.getConnection()) {
            // Tắt tự động lưu từng lệnh lẻ (auto-commit) để gom tất cả thao tác ghi vào một transaction duy nhất
            conn.setAutoCommit(false);
            try {
                // Nếu có danh sách người dùng, thực hiện thêm mới hoặc cập nhật hàng loạt vào bảng users
                if (snapshot.getUsers() != null) {
                    userDAO.upsertAll(conn, snapshot.getUsers());
                }
                // Nếu có danh sách sản phẩm, thực hiện thêm mới hoặc cập nhật hàng loạt vào bảng products
                if (snapshot.getProducts() != null) {
                    productDAO.upsertAll(conn, snapshot.getProducts());
                }
                // Nếu có danh sách phiên đấu giá, lưu thông tin phiên và đồng bộ lịch sử đặt giá tương ứng
                if (snapshot.getAuctions() != null) {
                    // Thêm mới hoặc cập nhật thông tin các phiên đấu giá vào bảng auctions
                    auctionDAO.upsertAll(conn, snapshot.getAuctions());
                    for (Auction auction : snapshot.getAuctions().values()) {
                        // Duyệt qua từng phiên đấu giá để ghi đè lại toàn bộ lịch sử đặt giá vào bảng bids
                        bidDAO.replaceBidsForAuction(conn, auction.getAuctionId(), auction.getBidHistory());
                    }
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw new IOException("Lỗi lưu dữ liệu xuống SQLite", e);
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IOException("Lỗi kết nối SQLite khi lưu dữ liệu", e);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Serializable> T load(String filePath) throws IOException {
        if (filePath == null || !Files.exists(Path.of(filePath))) {
            return null;
        }
        DatabaseManager manager = getManager(filePath);
        try (Connection conn = manager.getConnection()) {
            Map<String, User> users = userDAO.findAll(conn);
            Map<String, Product> products = productDAO.findAll(conn);
            Map<String, Auction> auctions = auctionDAO.findAll(conn, products, users);
            for (Auction auction : auctions.values()) {
                // Truy vấn danh sách các lượt đặt giá của phiên hiện tại theo thứ tự thời gian tăng dần
                List<Bid> bids = bidDAO.findByAuctionId(conn, auction.getAuctionId());
                // Khôi phục hoàn chỉnh trạng thái phiên đấu giá kèm danh sách lượt đặt giá vừa đọc được
                auction.restoreFromPersistence(
                        auction.getEndsAt(),
                        auction.getCurrentPrice(),
                        auction.getStatus(),
                        bids,
                        auction.getFollowerIds());
            }
            return (T) new AuctionDataSnapshot(users, products, auctions);
        } catch (SQLException e) {
            throw new IOException("Lỗi khôi phục dữ liệu từ SQLite", e);
        }
    }
}