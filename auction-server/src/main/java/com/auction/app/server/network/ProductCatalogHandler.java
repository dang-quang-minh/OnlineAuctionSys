package com.auction.app.server.network;

import com.auction.app.common.dto.NetworkMessage;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.ProductUpdateDTO;
import com.auction.app.common.model.product.Art;
import com.auction.app.common.model.product.Artifact;
import com.auction.app.common.model.product.Product;
import com.auction.app.common.model.product.ProductFactory;
import com.auction.app.common.model.product.Vehicle;
import com.auction.app.common.model.user.Seller;
import com.auction.app.common.model.user.User;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Function;

/**
 * Điều phối xử lý các thông điệp danh mục sản phẩm
 */
public class ProductCatalogHandler {
    private static final System.Logger LOGGER = System.getLogger(ProductCatalogHandler.class.getName());

    private final Map<String, Product> productStore;
    private final Runnable onDataChanged;
    private final Predicate<String> inAuctionChecker;
    private final Function<String, String> listingStatusResolver;
    private final Object snapshotLock;


    // Constructor mặc định dùng cho Unit Test và chạy độc lập khi chưa tích hợp lưu file:
    // - ConcurrentHashMap: tạo kho lưu tạm trên RAM, an toàn đa luồng khi nhiều Client kết nối.
    // - () -> { }: hàm callback lưu file rỗng (no-op) để tránh lỗi NullPointerException.
    public ProductCatalogHandler() {
        this(new ConcurrentHashMap<>(), () -> {
        });
    }

    public ProductCatalogHandler(Map<String, Product> productStore, Runnable onDataChanged) {
        this(productStore, onDataChanged, id -> false);
    }

    public ProductCatalogHandler(
            Map<String, Product> productStore,
            Runnable onDataChanged,
            Predicate<String> inAuctionChecker) {
        this(productStore, onDataChanged, inAuctionChecker, new Object());
    }

    /** Dùng chung khóa lưu với server để map sản phẩm và danh sách của Seller được cập nhật cùng nhau. */
    public ProductCatalogHandler(
            Map<String, Product> productStore,
            Runnable onDataChanged,
            Predicate<String> inAuctionChecker,
            Object snapshotLock) {
        this(
                productStore,
                onDataChanged,
                inAuctionChecker,
                id -> inAuctionChecker.test(id) ? "Đã lên sàn" : "Chưa lên sàn",
                snapshotLock);
    }

    /** Dùng chung khóa lưu với server để map sản phẩm và danh sách của Seller được cập nhật cùng nhau. */
    public ProductCatalogHandler(
            Map<String, Product> productStore,
            Runnable onDataChanged,
            Predicate<String> inAuctionChecker,
            Function<String, String> listingStatusResolver,
            Object snapshotLock) {
        this.productStore = Objects.requireNonNull(productStore, "productStore");
        this.onDataChanged = Objects.requireNonNull(onDataChanged, "onDataChanged");
        this.inAuctionChecker = Objects.requireNonNull(inAuctionChecker, "inAuctionChecker");
        this.listingStatusResolver = Objects.requireNonNull(listingStatusResolver, "listingStatusResolver");
        this.snapshotLock = Objects.requireNonNull(snapshotLock, "snapshotLock");
    }

    // Cổng điều phối yêu cầu quản lý sản phẩm cho Seller (xem danh sách, thêm, sửa, xóa) kèm đồng bộ dữ liệu đa luồng.
    public NetworkMessage handle(NetworkMessage message, User currentUser) {
        //kiểm tra tính hợp lệ đầu vào
        if (message == null) {
            return new NetworkMessage(NetworkMessage.ERROR, "Message không được để trống.");
        }

        //Xác thực quyền bán hàng
        if (currentUser == null || !currentUser.canSell() || !(currentUser instanceof Seller seller)) {
            return new NetworkMessage(NetworkMessage.ERROR, "Bạn không có quyền quản lý sản phẩm.");
        }

        synchronized (snapshotLock) {
            return switch (message.getType()) {
                case NetworkMessage.PRODUCT_LIST -> handleList(seller);
                case NetworkMessage.PRODUCT_CREATE -> handleCreate(message, seller);
                case NetworkMessage.PRODUCT_UPDATE -> handleUpdate(message, seller);
                case NetworkMessage.PRODUCT_DELETE -> handleDelete(message, seller);
                default -> new NetworkMessage(
                        NetworkMessage.ERROR, "Loại thông điệp sản phẩm không hỗ trợ: " + message.getType()
                );
            };
        }
    }

    // Lọc toàn bộ sản phẩm thuộc quyền sở hữu của Seller hiện tại và đóng gói thành danh sách ProductDetailDTO.
    public NetworkMessage handleList(Seller seller) {
        ArrayList<ProductDetailDTO> list = new ArrayList<>();
        synchronized (snapshotLock) {
            for (Product product : productStore.values()) {
                if (seller.getId().equals(product.getSellerId())) {
                    list.add(toDetailDTO(product));
                }
            }
        }
        return new NetworkMessage(NetworkMessage.PRODUCT_LIST_RESULT, list);
    }

    // Chuyển đổi đối tượng Product sang ProductDetailDTO,
    // trích xuất thêm thuộc tính đặc thù theo từng loại (Art, Artifact, Vehicle).
    private ProductDetailDTO toDetailDTO(Product product) {
        String artist = null;
        String origin = null;
        Integer manufacturingYear = null;

        if (product instanceof Art art) {
            artist = art.getArtist();
        } else if (product instanceof Artifact artifact) {
            origin = artifact.getOrigin();
        } else if (product instanceof Vehicle vehicle) {
            manufacturingYear = vehicle.getManufacturingYear();
        }


        return new ProductDetailDTO(
                product.getId(),
                product.getSellerId(),
                product.getProductType(),
                product.getName(),
                product.getStartingPrice(),
                artist,
                origin,
                manufacturingYear,
                listingStatusResolver.apply(product.getId())
        );
    }

    // Tạo sản phẩm mới từ ProductInputDTO thông qua ProductFactory, sinh mã ngẫu nhiên và lưu vào hệ thống.
    private NetworkMessage handleCreate(NetworkMessage message, Seller seller) {
        if (!(message.getPayload() instanceof ProductInputDTO input)) {
            return new NetworkMessage(NetworkMessage.ERROR, "Payload PRODUCT_CREATE không hợp lệ");
        }
        try {
            String productId = "PROD-" + UUID.randomUUID().toString().substring(0, 8);
            Map<String, Object> attributes = buildAttributes(input);
            Product product = ProductFactory.createProduct(
                    input.type(),
                    productId,
                    seller.getId(),
                    input.name(),
                    input.startingPrice(),
                    attributes
            );
            return persistProductChange(seller, productId, product, "Thêm sản phẩm thành công");
        } catch (IllegalArgumentException e) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO("", false, e.getMessage()));
        }
    }

    // Gom các thuộc tính mở rộng (tác giả, xuất xứ, năm sản xuất) từ DTO vào Map để khởi tạo đúng lớp con của Product.
    private Map<String, Object> buildAttributes(ProductInputDTO input) {
        Map<String, Object> attributes = new HashMap<>();
        if (input.artist() != null) {
            attributes.put("artist", input.artist());
        }
        if (input.origin() != null) {
            attributes.put("origin", input.origin());
        }
        if (input.manufacturingYear() != null) {
            attributes.put("manufacturingYear", input.manufacturingYear());
        }
        return attributes;
    }

    // Cập nhật thông tin sản phẩm sau khi kiểm tra quyền sở hữu, loại sản phẩm và đảm bảo sản phẩm chưa mở đấu giá.
    private NetworkMessage handleUpdate(NetworkMessage message, Seller seller) {
        if (!(message.getPayload() instanceof ProductUpdateDTO updateDto) || updateDto.product() == null) {
            return new NetworkMessage(NetworkMessage.ERROR, "Payload PRODUCT_UPDATE không hợp lệ.");
        }
        String productId = updateDto.productId();
        ProductInputDTO input = updateDto.product();

        if (productId == null || productId.isBlank()) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO("", false, "Mã sản phẩm không được để trống."));
        }

        Product existing = productStore.get(productId);
        if (existing == null) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không tìm thấy sản phẩm."));
        }
        if (!seller.getId().equals(existing.getSellerId())) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Bạn không có quyền sửa sản phẩm của người khác."));
        }
        if (inAuctionChecker.test(productId)) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không thể sửa sản phẩm đang trong phiên đấu giá."));
        }
        if (input.type() != null && !existing.getProductType().equalsIgnoreCase(input.type().trim())) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không được phép thay đổi loại sản phẩm."));
        }
        try {
            Product updated = ProductFactory.createProduct(
                    existing.getProductType(),
                    productId,
                    seller.getId(),
                    input.name(),
                    input.startingPrice(),
                    buildAttributes(input)
            );
            return persistProductChange(seller, productId, updated, "Cập nhật sản phẩm thành công.");
        } catch (IllegalArgumentException e) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, e.getMessage()));
        }
    }

    // Xóa sản phẩm nếu thuộc quyền sở hữu của Seller và hiện không nằm trong bất kỳ phiên đấu giá nào.
    private NetworkMessage handleDelete(NetworkMessage message, Seller seller) {
        if (!(message.getPayload() instanceof String productId) || productId.isBlank()) {
            return new NetworkMessage(NetworkMessage.ERROR, "Payload PRODUCT_DELETE không hợp lệ.");
        }
        Product existing = productStore.get(productId);
        if (existing == null) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không tìm thấy sản phẩm."));
        }
        if (!seller.getId().equals(existing.getSellerId())) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Bạn không có quyền xóa sản phẩm của người khác."));
        }
        if (inAuctionChecker.test(productId)) {
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không thể xóa sản phẩm đang trong phiên đấu giá."));
        }
        return persistProductChange(seller, productId, null, "Xóa sản phẩm thành công.");
    }

    // Áp dụng thay đổi vào bộ nhớ, gọi callback lưu xuống đĩa và tự động hoàn tác (rollback) nếu ghi thất bại.
    private NetworkMessage persistProductChange(Seller seller, String productId, Product product, String message) {
        Product previous = productStore.get(productId);
        replaceProduct(seller, productId, product);
        try {
            onDataChanged.run();
        } catch (RuntimeException exception) {
            replaceProduct(seller, productId, previous);
            if (!(exception instanceof UncheckedIOException)) {
                throw exception;
            }
            LOGGER.log(System.Logger.Level.WARNING, "Không thể lưu thay đổi sản phẩm.", exception);
            return new NetworkMessage(NetworkMessage.PRODUCT_RESULT,
                    new ProductResultDTO(productId, false, "Không thể lưu thay đổi sản phẩm. Vui lòng thử lại."));
        }
        return new NetworkMessage(NetworkMessage.PRODUCT_RESULT, new ProductResultDTO(productId, true, message));
    }

    // Đồng bộ thao tác thêm, thay thế hoặc xóa sản phẩm giữa danh sách của Seller và productStore.
    private void replaceProduct(Seller seller, String productId, Product product) {
        seller.removeProduct(productId);
        if (product == null) {
            productStore.remove(productId);
        } else {
            seller.addProduct(product);
            productStore.put(productId, product);
        }
    }

    // Tìm kiếm và trả về sản phẩm theo mã nếu sản phẩm tồn tại và thuộc quyền sở hữu của Seller.
    public Product findOwnedProduct(String productId, Seller seller) {
        if (productId == null || productId.isBlank() || seller == null) {
            return null;
        }
        synchronized (snapshotLock) {
            Product product = productStore.get(productId);
            if (product == null || !seller.getId().equals(product.getSellerId())) {
                return null;
            }
            return product;
        }
    }
}
