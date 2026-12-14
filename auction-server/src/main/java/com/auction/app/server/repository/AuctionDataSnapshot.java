package com.auction.app.server.repository;

import com.auction.app.common.model.Auction;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.user.User;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * Đối tượng đóng gói toàn bộ trạng thái dữ liệu của hệ thống đấu giá để tuần tự hóa.
 * Gồm 3 miền dữ liệu chính: tài khoản (users), sản phẩm (products) và phiên đấu giá (auctions).
 */
public class AuctionDataSnapshot implements Serializable {
    private static final long serialVersionUID = 1L;

    private Map<String, User> users;
    private Map<String, Product> products;
    private Map<String, Auction> auctions;
    // Snapshot cũ không có cờ này, nên vẫn được phép khôi phục sản phẩm từ Seller hoặc Auction.
    private boolean completeProductCatalog;

    // Khởi tạo snapshot rỗng với đủ 3 bản đồ dữ liệu để không bao giờ bị null
    public AuctionDataSnapshot() {
        this(null, null, null);
    }

    // Tạo bản sao độc lập (defensive copy) từ các map truyền vào để tránh thay đổi ngoài ý muốn khi ghi file
    public AuctionDataSnapshot(
            Map<String, User> users,
            Map<String, Product> products,
            Map<String, Auction> auctions) {
        this.users = users != null ? new HashMap<>(users) : new HashMap<>();
        this.products = products != null ? new HashMap<>(products) : new HashMap<>();
        this.completeProductCatalog = products != null;
        this.auctions = auctions != null ? new HashMap<>(auctions) : new HashMap<>();
    }

    // Tự động chạy khi giải tuần tự hóa file cũ: đảm bảo các map bị null (từ bản snapshot trước đây)
    // được chuyển thành HashMap rỗng thay vì gây NullPointerException lúc khôi phục
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        if (this.users == null) {
            this.users = new HashMap<>();
        }
        if (this.products == null) {
            this.products = new HashMap<>();
            this.completeProductCatalog = false;
        }
        if (this.auctions == null) {
            this.auctions = new HashMap<>();
        }
    }

    public Map<String, User> getUsers() {
        return users;
    }

    // Cập nhật danh sách tài khoản trong snapshot, luôn chuẩn hóa null thành map rỗng
    public void setUsers(Map<String, User> users) {
        this.users = users != null ? new HashMap<>(users) : new HashMap<>();
    }

    public Map<String, Product> getProducts() {
        return products;
    }

    /** Cho biết danh mục đã được lưu đầy đủ, kể cả khi danh mục trống. */
    public boolean hasCompleteProductCatalog() {
        return completeProductCatalog;
    }

    // Cập nhật danh sách sản phẩm trong snapshot, luôn chuẩn hóa null thành map rỗng
    public void setProducts(Map<String, Product> products) {
        this.products = products != null ? new HashMap<>(products) : new HashMap<>();
        this.completeProductCatalog = products != null;
    }

    public Map<String, Auction> getAuctions() {
        return auctions;
    }

    // Cập nhật danh sách phiên đấu giá trong snapshot, luôn chuẩn hóa null thành map rỗng
    public void setAuctions(Map<String, Auction> auctions) {
        this.auctions = auctions != null ? new HashMap<>(auctions) : new HashMap<>();
    }
}
