package com.auction.app.server.dao;

import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Artifact;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.product.Vehicle;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public class ProductDAO {

    /**
     * Thêm mới hoặc cập nhật hàng loạt thông tin sản phẩm vào bảng {@code products}.
     * Tự động phân loại và lưu các thuộc tính đặc thù tương ứng với từng lớp con
     * ({@link Art}, {@link Artifact}, {@link Vehicle}) trong cùng một lô truy vấn.
     *
     * @param conn     kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @param products bản đồ ánh xạ từ mã sản phẩm sang đối tượng {@link Product}
     * @throws SQLException nếu có lỗi xảy ra trong quá trình thực thi truy vấn lô
     */
    public void upsertAll(Connection conn, Map<String, Product> products) throws SQLException {
        String sql = """
                INSERT INTO products (
                    id, seller_id, name, starting_price, product_type, artist, origin, manufacturing_year
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    seller_id = excluded.seller_id,
                    name = excluded.name,
                    starting_price = excluded.starting_price,
                    product_type = excluded.product_type,
                    artist = excluded.artist,
                    origin = excluded.origin,
                    manufacturing_year = excluded.manufacturing_year;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (Product product : products.values()) {
                // Gán các thuộc tính chung của lớp cha Product
                ps.setString(1, product.getId());
                ps.setString(2, product.getSellerId());
                ps.setString(3, product.getName());
                ps.setDouble(4, product.getStartingPrice());

                // Cột phân biệt loại thực thể (ART, ARTIFACT, VEHICLE)
                ps.setString(5, product.getProductType());

                // Kiểm tra kiểu thực tế của lớp con để gán đúng cột thuộc tính riêng và đặt NULL các cột còn lại
                if (product instanceof Art art) {
                    // Tranh nghệ thuật: chỉ lưu tên tác giả (artist)
                    ps.setString(6, art.getArtist());
                    ps.setNull(7, Types.VARCHAR);
                    ps.setNull(8, Types.INTEGER);
                } else if (product instanceof Artifact artifact) {
                    // Cổ vật: chỉ lưu nguồn gốc xuất xứ (origin)
                    ps.setNull(6, Types.VARCHAR);
                    ps.setString(7, artifact.getOrigin());
                    ps.setNull(8, Types.INTEGER);
                } else if (product instanceof Vehicle vehicle) {
                    // Phương tiện: chỉ lưu năm sản xuất (manufacturing_year)
                    ps.setNull(6, Types.VARCHAR);
                    ps.setNull(7, Types.VARCHAR);
                    ps.setInt(8, vehicle.getManufacturingYear());
                } else {
                    ps.setNull(6, Types.VARCHAR);
                    ps.setNull(7, Types.VARCHAR);
                    ps.setNull(8, Types.INTEGER);
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /**
     * Truy vấn toàn bộ danh sách sản phẩm từ bảng {@code products} và ánh xạ thành các đối tượng {@link Product}.
     * Tự động khởi tạo đúng lớp con ({@link Art}, {@link Artifact}, {@link Vehicle}) dựa theo
     * giá trị cột {@code product_type} cùng thuộc tính đặc thù tương ứng.
     *
     * @param conn kết nối JDBC đang mở tới cơ sở dữ liệu SQLite
     * @return bản đồ ánh xạ từ mã sản phẩm sang đối tượng {@link Product}
     * @throws SQLException nếu có lỗi truy vấn hoặc gặp loại sản phẩm không hợp lệ trong cơ sở dữ liệu
     */
    public Map<String, Product> findAll(Connection conn) throws SQLException {
        Map<String, Product> result = new LinkedHashMap<>();
        //Lấy đầy đủ các cột dữ liệu chung lẫn các cột thuộc tính riêng của sản phẩm.
        String sql = """
                SELECT id, seller_id, name, starting_price, product_type, artist, origin, manufacturing_year
                FROM products
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString("id");
                String sellerId = rs.getString("seller_id");
                String name = rs.getString("name");
                double startingPrice = rs.getDouble("starting_price");
                String type = rs.getString("product_type");

                Product product = switch (type.toUpperCase(Locale.ROOT)) {
                    case "ART" -> new Art(id, sellerId, name, startingPrice, rs.getString("artist"));
                    case "ARTIFACT" -> new Artifact(id, sellerId, name, startingPrice, rs.getString("origin"));
                    case "VEHICLE" -> new Vehicle(
                            id, sellerId, name, startingPrice, rs.getInt("manufacturing_year"));
                    default -> throw new SQLException("Loại sản phẩm không hợp lệ trong DB: " + type);
                };
                result.put(id, product);
            }
        }
        return result;
    }
}