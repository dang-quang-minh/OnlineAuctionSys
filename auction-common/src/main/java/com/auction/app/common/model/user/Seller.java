package com.auction.app.common.model.user;

import com.auction.app.common.model.product.Product;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Người dùng có thể đưa sản phẩm lên đấu giá. */
public class Seller extends User {
    private static final long serialVersionUID = 1L;

    private final List<Product> products = new ArrayList<>();

    public Seller(String id, String username, String password, String email) {
        super(id, username, password, email);
    }

    @Serial
    private void writeObject(ObjectOutputStream out) throws IOException {
        ObjectOutputStream.PutField fields = out.putFields();
        synchronized (this) {
            fields.put("products", new ArrayList<>(products));
        }
        out.writeFields();
    }

    @Override
    public String getRole() {
        return "SELLER";
    }

    @Override
    public boolean canSell() {
        return true;
    }

    // Thêm sản phẩm vào kho
    public synchronized void addProduct(Product product) {
        Objects.requireNonNull(product, "product cannot be null");
        products.add(product);
    }

    // Xóa sản phẩm ra khỏi kho
    public synchronized boolean removeProduct(String productId) {
        Objects.requireNonNull(productId, "productId cannot be null");
        return products.removeIf(product -> productId.equals(product.getId()));
    }

    // Kiểm tra sản phẩm có thuộc quyền sở hữu của người bán không
    public synchronized boolean ownsProduct(String productId) {
        if (productId == null) {
            return false;
        }
        return products.stream().anyMatch(product -> productId.equals(product.getId()));
    }

    // Lấy ra danh sách sản phẩm của người bán
    public synchronized List<Product> getProducts() {
        return Collections.unmodifiableList(new ArrayList<>(products));
    }
}
