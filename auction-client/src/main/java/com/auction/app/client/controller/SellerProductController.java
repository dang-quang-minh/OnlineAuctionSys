package com.auction.app.client.controller;

import com.auction.app.client.network.ClientSession;
import com.auction.app.client.view.ViewNavigator;
import com.auction.app.client.view.DialogStyler;
import com.auction.app.common.dto.CreateAuctionRequestDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.dto.ProductInputDTO;
import com.auction.app.common.dto.ProductResultDTO;
import com.auction.app.common.dto.ProductUpdateDTO;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class SellerProductController {

    @FXML
    private TableView<ProductDetailDTO> productTable;
    @FXML
    private TableColumn<ProductDetailDTO, String> idColumn;
    @FXML
    private TableColumn<ProductDetailDTO, String> typeColumn;
    @FXML
    private TableColumn<ProductDetailDTO, String> nameColumn;
    @FXML
    private TableColumn<ProductDetailDTO, String> priceColumn;
    @FXML
    private TableColumn<ProductDetailDTO, String> detailColumn;

    private static final String STATUS_ON_FLOOR = "Đã lên sàn";
    private static final String STATUS_SOLD = "Đã bán";
    private static final String STATUS_NOT_ON_FLOOR = "Chưa lên sàn";

    @FXML
    private TableColumn<ProductDetailDTO, String> auctionStatusColumn;

    @FXML
    private Label formTitleLabel;
    @FXML
    private ComboBox<String> typeComboBox;
    @FXML
    private TextField nameField;
    @FXML
    private TextField priceField;

    @FXML
    private VBox artistBox;
    @FXML
    private TextField artistField;
    @FXML
    private VBox originBox;
    @FXML
    private TextField originField;
    @FXML
    private VBox yearBox;
    @FXML
    private TextField yearField;

    @FXML
    private Button createButton;
    @FXML
    private Button updateButton;
    @FXML
    private Button deleteButton;
    @FXML
    private Button openAuctionButton;
    @FXML
    private Label statusLabel;

    private ProductDetailDTO selectedProduct;

    @FXML
    private void initialize() {
        setupTable();
        setupTypeSelector();
        loadProducts();
    }

    // Cấu hình các cột dữ liệu, định dạng hiển thị tiền tệ/thẻ phân loại
    // và sự kiện chọn dòng cho bảng quản lý sản phẩm của Seller.
    private void setupTable() {
        // Khởi tạo bộ định dạng số theo chuẩn Việt Nam
        NumberFormat currencyFormat = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"));

        // 1. Ánh xạ dữ liệu từ đối tượng Product sang từng cột trong TableView thông qua SimpleStringProperty:
        // Rút gọn mã sản phẩm (UUID/ID dài) cho dễ nhìn trên bảng.
        idColumn.setCellValueFactory(data -> new SimpleStringProperty(shortProductId(
                data.getValue().productId())));
        // Hiển thị loại sản phẩm
        typeColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().type()));
        // Hiển thị tên sản phẩm.
        nameColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().name()));
        // Định dạng giá khởi điểm kèm đơn vị tiền tệ "đ".
        priceColumn.setCellValueFactory(data -> new SimpleStringProperty(
                currencyFormat.format(data.getValue().startingPrice()) + " đ"));
        // Định dạng thông số đặc thù theo từng loại sản phẩm.
        detailColumn.setCellValueFactory(data -> new SimpleStringProperty(formatSpecificDetail(data.getValue())));

        if (auctionStatusColumn != null) {
            auctionStatusColumn.setCellValueFactory(data -> new SimpleStringProperty(
                    formatAuctionStatus(data.getValue().auctionStatus())));
            auctionStatusColumn.setCellFactory(column -> new TableCell<>() {
                @Override
                protected void updateItem(String status, boolean empty) {
                    super.updateItem(status, empty);
                    if (empty || status == null || status.isBlank()) {
                        setText(null);
                        setStyle("");
                        return;
                    }
                    setText(status);
                    if (STATUS_SOLD.equalsIgnoreCase(status)) {
                        setStyle("-fx-text-fill: #22c55e; -fx-font-weight: bold;");
                    } else if (STATUS_ON_FLOOR.equalsIgnoreCase(status)) {
                        setStyle("-fx-text-fill: #f59e0b; -fx-font-weight: bold;");
                    } else {
                        setStyle("-fx-text-fill: #9ca3af;");
                    }
                }
            });
        }

        // 2. Tùy biến giao diện cột Loại sản phẩm (typeColumn)
        // thành dạng nhãn thẻ bo góc (Badge) nổi bật thay vì chữ thuần túy.
        typeColumn.setCellFactory(column -> new TableCell<>() {
            private final Label badge = new Label();

            {
                // Gắn lớp CSS "product-type-badge" một lần duy nhất khi khởi tạo ô để tạo kiểu nền và bo góc.
                badge.getStyleClass().add("product-type-badge");
            }

            @Override
            protected void updateItem(String type, boolean empty) {
                super.updateItem(type, empty);
                // Dọn sạch ô nếu dòng trống hoặc không có dữ liệu loại sản phẩm (tránh lỗi hiển thị lặp khi cuộn bảng).
                if (empty || type == null || type.isBlank()) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                // Gán tên loại vào thẻ badge và hiển thị dưới dạng node đồ họa (Graphic).
                badge.setText(type);
                setText(null);
                setGraphic(badge);
            }
        });

        productTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null) {
                populateFormForEdit(newVal);
            }
        });
    }

    // Rút gọn mã định danh sản phẩm (UUID dài)
    // thành chuỗi "#6-ký-tự-cuối" để hiển thị gọn gàng trên bảng mà vẫn dễ phân biệt.
    private static String shortProductId(String productId) {
        if (productId == null || productId.length() <= 7) {
            return productId;
        }
        return "#" + productId.substring(productId.length() - 6);
    }

    private static String formatAuctionStatus(String rawStatus) {
        return rawStatus != null && !rawStatus.isBlank() ? rawStatus : STATUS_NOT_ON_FLOOR;
    }

    private static boolean isAlreadyOnFloor(ProductDetailDTO dto) {
        if (dto == null) {
            return false;
        }
        String status = formatAuctionStatus(dto.auctionStatus());
        return STATUS_ON_FLOOR.equalsIgnoreCase(status) || STATUS_SOLD.equalsIgnoreCase(status);
    }

    // Định dạng chuỗi thông tin chi tiết đặc thù tùy theo từng phân loại sản phẩm (Nghệ thuật / Cổ vật / Phương tiện).
    private String formatSpecificDetail(ProductDetailDTO dto) {
        if (dto.type() == null) {
            return "";
        }
        return switch (dto.type().toUpperCase(Locale.ROOT)) {
            case "ART" -> "Tác giả: " + (dto.artist() != null ? dto.artist() : "");
            case "ARTIFACT" -> "Xuất xứ: " + (dto.origin() != null ? dto.origin() : "");
            case "VEHICLE" -> "Năm SX: " + (dto.manufacturingYear() != null ? dto.manufacturingYear() : "");
            default -> "";
        };
    }

    // Khởi tạo danh sách chọn loại sản phẩm (ART, ARTIFACT, VEHICLE),
    // lắng nghe sự thay đổi để ẩn/hiện các trường nhập liệu đặc thù
    // và đặt mặc định là "ART".
    private void setupTypeSelector() {
        typeComboBox.setItems(FXCollections.observableArrayList("ART", "ARTIFACT", "VEHICLE"));
        typeComboBox.valueProperty().addListener((obs, oldType, newType) -> updateDynamicFields(newType));
        typeComboBox.setValue("ART");
    }

    // Ẩn/hiện linh hoạt các ô nhập thuộc tính riêng tương ứng với loại sản phẩm đang chọn.
    private void updateDynamicFields(String type) {
        boolean isArt = "ART".equalsIgnoreCase(type);
        boolean isArtifact = "ARTIFACT".equalsIgnoreCase(type);
        boolean isVehicle = "VEHICLE".equalsIgnoreCase(type);

        artistBox.setVisible(isArt);
        artistBox.setManaged(isArt);

        originBox.setVisible(isArtifact);
        originBox.setManaged(isArtifact);

        yearBox.setVisible(isVehicle);
        yearBox.setManaged(isVehicle);
    }

    // Đổ dữ liệu của sản phẩm được chọn từ bảng lên biểu mẫu (Form),
    // đồng thời chuyển trạng thái giao diện từ "Thêm mới" sang "Cập nhật / Xóa / Mở đấu giá".
    private void populateFormForEdit(ProductDetailDTO dto) {
        selectedProduct = dto;
        formTitleLabel.setText("Cập nhật sản phẩm: " + dto.productId());
        typeComboBox.setValue(dto.type());
        typeComboBox.setDisable(true); // Không đổi loại khi cập nhật

        nameField.setText(dto.name());
        priceField.setText(String.valueOf(dto.startingPrice()));
        artistField.setText(dto.artist() != null ? dto.artist() : "");
        originField.setText(dto.origin() != null ? dto.origin() : "");
        yearField.setText(dto.manufacturingYear() != null ? String.valueOf(dto.manufacturingYear()) : "");

        createButton.setVisible(false);
        createButton.setManaged(false);
        updateButton.setVisible(true);
        updateButton.setManaged(true);
        deleteButton.setVisible(true);
        deleteButton.setManaged(true);
        if (openAuctionButton != null) {
            openAuctionButton.setDisable(isAlreadyOnFloor(dto));
        }
    }

    // Đặt lại (Reset) toàn bộ biểu mẫu về trạng thái trống ban đầu, hủy chọn dòng trên bảng
    // và chuyển giao diện về chế độ "Thêm sản phẩm mới".
    @FXML
    private void handleClearForm() {
        selectedProduct = null;
        productTable.getSelectionModel().clearSelection();
        formTitleLabel.setText("Thêm sản phẩm mới");
        typeComboBox.setDisable(false);
        typeComboBox.setValue("ART");

        nameField.clear();
        priceField.clear();
        artistField.clear();
        originField.clear();
        yearField.clear();

        createButton.setVisible(true);
        createButton.setManaged(true);
        updateButton.setVisible(false);
        updateButton.setManaged(false);
        deleteButton.setVisible(false);
        deleteButton.setManaged(false);
        if (openAuctionButton != null) {
            openAuctionButton.setDisable(true);
        }
        statusLabel.setText(productTable.getItems().isEmpty()
                ? ""
                : productTable.getItems().size() + " sản phẩm");
    }

    // Xử lý sự kiện thêm sản phẩm mới: kiểm tra dữ liệu đầu vào từ form
    // và gửi yêu cầu tạo sản phẩm bất đồng bộ lên Server.
    @FXML
    private void handleCreate() {
        ProductInputDTO input = buildInputFromForm();
        if (input == null) {
            return;
        }

        statusLabel.setText("Đang tạo sản phẩm...");
        try {
            // Gửi gói tin tạo sản phẩm qua ClientSession;
            // dùng Platform.runLater để cập nhật giao diện an toàn khi có phản hồi từ luồng mạng.
            ClientSession.getInstance().createProduct(
                    input,
                    result -> Platform.runLater(() -> onMutationSuccess(result)),
                    error -> Platform.runLater(() -> statusLabel.setText("Lỗi: " + error)));
        } catch (IOException e) {
            statusLabel.setText("Lỗi kết nối: " + e.getMessage());
        }
    }

    // Xử lý sự kiện cập nhật thông tin sản phẩm đang chọn: đóng gói mã sản phẩm kèm dữ liệu mới và gửi lên Server.
    @FXML
    private void handleUpdate() {
        if (selectedProduct == null) {
            return;
        }
        ProductInputDTO input = buildInputFromForm();
        if (input == null) {
            return;
        }

        statusLabel.setText("Đang cập nhật sản phẩm...");
        try {
            // Bọc mã định danh sản phẩm cũ (productId) cùng dữ liệu mới (input) vào ProductUpdateDTO
            // để Server xác định đúng bản ghi cần sửa.
            ClientSession.getInstance().updateProduct(
                    new ProductUpdateDTO(selectedProduct.productId(), input),
                    result -> Platform.runLater(() -> onMutationSuccess(result)),
                    error -> Platform.runLater(() -> statusLabel.setText("Lỗi: " + error)));
        } catch (IOException e) {
            statusLabel.setText("Lỗi kết nối: " + e.getMessage());
        }
    }

    // Xử lý sự kiện xóa sản phẩm: hiển thị hộp thoại cảnh báo xác nhận trước khi gửi lệnh xóa vĩnh viễn lên Server.
    @FXML
    private void handleDelete() {
        if (selectedProduct == null) {
            return;
        }

        // Hiển thị hộp thoại xác nhận (đồng bộ giao diện Light/Dark theme qua DialogStyler) để tránh thao tác xóa nhầm.
        ButtonType cancelButton = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType deleteConfirmButton = new ButtonType("Xóa sản phẩm", ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> confirm = new Dialog<>();
        DialogStyler.apply(confirm, productTable);
        confirm.setTitle("Xác nhận xóa");
        confirm.setHeaderText("Xóa sản phẩm khỏi kho?");

        NumberFormat currencyFormat = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"));
        Label productLabel = new Label(selectedProduct.name());
        productLabel.getStyleClass().add("pay-dialog-product");
        productLabel.setWrapText(true);
        Label metaLabel = new Label("Mã SP: " + shortProductId(selectedProduct.productId())
                + "  ·  Giá khởi điểm: " + currencyFormat.format(selectedProduct.startingPrice()) + " đ");
        metaLabel.getStyleClass().add("pay-dialog-meta");
        VBox card = new VBox(6, productLabel, metaLabel);
        card.getStyleClass().add("pay-dialog-card");

        Label noteLabel = new Label("Thao tác này không thể hoàn tác.");
        noteLabel.getStyleClass().add("pay-dialog-note");

        VBox content = new VBox(10, card, noteLabel);
        content.setPrefWidth(360);
        confirm.getDialogPane().setContent(content);
        confirm.getDialogPane().getButtonTypes().setAll(cancelButton, deleteConfirmButton);
        Node deleteNode = confirm.getDialogPane().lookupButton(deleteConfirmButton);
        deleteNode.getStyleClass().add("dialog-danger-btn");
        ((Button) deleteNode).setDefaultButton(true);

        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isEmpty() || choice.get() != deleteConfirmButton) {
            return;
        }

        statusLabel.setText("Đang xóa sản phẩm...");
        try {
            // Gửi mã sản phẩm cần xóa lên Server và chờ phản hồi bất đồng bộ.
            ClientSession.getInstance().deleteProduct(
                    selectedProduct.productId(),
                    result -> Platform.runLater(() -> onMutationSuccess(result)),
                    error -> Platform.runLater(() -> statusLabel.setText("Lỗi: " + error)));
        } catch (IOException e) {
            statusLabel.setText("Lỗi kết nối: " + e.getMessage());
        }
    }

    // Hàm dùng chung xử lý kết quả phản hồi sau khi Thêm / Sửa / Xóa:
    // hiển thị thông báo, dọn sạch form và tải lại bảng nếu thành công.
    private void onMutationSuccess(ProductResultDTO result) {
        statusLabel.setText(result.message());
        if (result.success()) {
            handleClearForm();
            loadProducts();
        }
    }

    // Xử lý sự kiện khi người dùng nhấn nút làm mới: tải lại toàn bộ danh sách sản phẩm mới nhất từ Server.
    @FXML
    private void handleRefresh() {
        loadProducts();
    }

    // Xử lý sự kiện nhấn nút quay lại:
    // điều hướng người dùng từ trang quản lý sản phẩm trở về màn hình Dashboard chính (main-page.fxml).
    @FXML
    private void handleBack(ActionEvent event) throws IOException {
        ViewNavigator.open("main-page.fxml", (Node) event.getSource());
    }

    // Gửi yêu cầu lấy danh sách sản phẩm thuộc quyền sở hữu của Seller hiện tại lên Server theo cơ chế bất đồng bộ.
    private void loadProducts() {
        statusLabel.setText("Đang tải danh sách sản phẩm...");
        try {
            ClientSession.getInstance().requestSellerProducts(
                    products -> Platform.runLater(() -> updateTable(products)),
                    error -> Platform.runLater(() -> statusLabel.setText("Lỗi: " + error)));
        } catch (IOException e) {
            statusLabel.setText("Lỗi kết nối: " + e.getMessage());
        }
    }

    // Đổ danh sách sản phẩm nhận được từ Server vào TableView thông qua ObservableList
    // và cập nhật tổng số lượng lên thanh trạng thái.
    private void updateTable(List<ProductDetailDTO> products) {
        productTable.setItems(FXCollections.observableArrayList(products));
        statusLabel.setText("· " + products.size() + " sản phẩm");
    }

    // Thu thập, chuẩn hóa và kiểm tra tính hợp lệ (validate) toàn bộ dữ liệu từ biểu mẫu
    // trước khi đóng gói thành đối tượng ProductInputDTO để gửi lên Server.
    private ProductInputDTO buildInputFromForm() {
        // 1. Lấy loại sản phẩm và kiểm tra tên sản phẩm không được để trống (loại bỏ khoảng trắng thừa ở 2 đầu).
        String type = typeComboBox.getValue();
        String name = nameField.getText() != null ? nameField.getText().trim() : "";
        if (name.isEmpty()) {
            statusLabel.setText("Vui lòng nhập tên sản phẩm.");
            return null;
        }

        // 2. Chuẩn hóa và kiểm tra giá khởi điểm:
        // xóa dấu chấm phân cách hàng nghìn (ví dụ "1.000.000" -> "1000000"),
        // ép kiểu số thực và đảm bảo giá trị dương.
        double price;
        try {
            String priceText = priceField.getText().trim().replace(".", "");
            price = Double.parseDouble(priceText);
            if (price <= 0) {
                statusLabel.setText("Giá khởi điểm phải lớn hơn 0.");
                return null;
            }
        } catch (NumberFormatException e) {
            statusLabel.setText("Giá khởi điểm không hợp lệ.");
            return null;
        }

        // 3. Khởi tạo các thuộc tính đặc thù ở mức null;
        // chỉ thu thập và validate đúng trường tương ứng với loại sản phẩm đang chọn.
        String artist = null;
        String origin = null;
        Integer year = null;

        switch (type) {
            case "ART" -> {
                artist = artistField.getText() != null ? artistField.getText().trim() : "";
                if (artist.isEmpty()) {
                    statusLabel.setText("Vui lòng nhập tên tác giả.");
                    return null;
                }
            }
            case "ARTIFACT" -> {
                origin = originField.getText() != null ? originField.getText().trim() : "";
                if (origin.isEmpty()) {
                    statusLabel.setText("Vui lòng nhập xuất xứ cổ vật.");
                    return null;
                }
            }
            case "VEHICLE" -> {
                try {
                    year = Integer.parseInt(yearField.getText().trim());
                } catch (NumberFormatException e) {
                    statusLabel.setText("Năm sản xuất phải là số nguyên hợp lệ.");
                    return null;
                }
            }
        }

        // 4. Trả về DTO đã được làm sạch và hợp lệ hóa hoàn toàn.
        return new ProductInputDTO(type, name, price, artist, origin, year);
    }

    // Hiển thị nội dung thông báo lên nhãn trạng thái (statusLabel)
    // và đổi màu chữ trực tiếp theo trạng thái Lỗi (đỏ) hoặc Thành công (xanh lá).
    private void showStatus(String message, boolean isError) {
        if (statusLabel != null) {
            statusLabel.setStyle(isError ? "-fx-text-fill: #c62828;" : "-fx-text-fill: #2e7d32;");
            statusLabel.setText(message);
        }
    }

    // Xử lý sự kiện mở phiên đấu giá cho sản phẩm đang chọn:
    // hiển thị hộp thoại nhập thời lượng (phút),
    // kiểm tra hợp lệ và gửi yêu cầu lên Server.
    @FXML
    private void handleCreateAuction() {
        // 1. Lấy sản phẩm đang được chọn trực tiếp từ bảng; báo lỗi nếu người dùng chưa chọn dòng nào.
        ProductDetailDTO selected = productTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showStatus("Vui lòng chọn một sản phẩm trong bảng để tạo phiên đấu giá.", true);
            return;
        }

        // 2. Mở hộp thoại nhập liệu (mặc định gợi ý 60 phút)
        // kèm thông tin tóm tắt sản phẩm, đồng thời áp dụng Theme Sáng/Tối qua DialogStyler.
        ButtonType cancelButton = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType openButton = new ButtonType("Mở phiên", ButtonBar.ButtonData.OK_DONE);
        Dialog<String> dialog = new Dialog<>();
        DialogStyler.apply(dialog, productTable);
        dialog.setTitle("Mở phiên đấu giá");
        dialog.setHeaderText("Thiết lập phiên đấu giá mới");

        NumberFormat currencyFormat = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"));
        Label productLabel = new Label(selected.name());
        productLabel.getStyleClass().add("pay-dialog-product");
        productLabel.setWrapText(true);
        Label metaLabel = new Label("Giá khởi điểm: " + currencyFormat.format(selected.startingPrice()) + " đ");
        metaLabel.getStyleClass().add("pay-dialog-meta");
        VBox card = new VBox(6, productLabel, metaLabel);
        card.getStyleClass().add("pay-dialog-card");

        Label durationLabel = new Label("Thời lượng đấu giá (phút)");
        durationLabel.getStyleClass().add("pay-dialog-note");
        TextField durationField = new TextField("60");
        durationField.setPromptText("Ví dụ: 15, 30, 60...");

        VBox content = new VBox(10, card, durationLabel, durationField);
        content.setPrefWidth(360);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().setAll(cancelButton, openButton);
        Node openNode = dialog.getDialogPane().lookupButton(openButton);
        ((Button) openNode).setDefaultButton(true);
        dialog.setResultConverter(button -> button == openButton ? durationField.getText() : null);
        Platform.runLater(() -> {
            durationField.requestFocus();
            durationField.selectAll();
        });

        // 3. Xử lý kết quả khi người dùng nhấn Mở phiên trên hộp thoại:
        dialog.showAndWait().ifPresent(input -> {
            // Kiểm tra định dạng số nguyên và đảm bảo thời lượng phải lớn hơn 0 phút.
            long durationMinutes;
            try {
                durationMinutes = Long.parseLong(input.trim());
            } catch (NumberFormatException e) {
                showStatus("Thời lượng phải là số nguyên dương (tính bằng phút).", true);
                return;
            }
            if (durationMinutes <= 0) {
                showStatus("Thời lượng đấu giá phải lớn hơn 0 phút.", true);
                return;
            }

            // 4. Đóng gói mã sản phẩm và thời lượng vào CreateAuctionRequestDTO rồi gửi bất đồng bộ lên Server.
            try {
                ClientSession.getInstance().createAuction(
                        new CreateAuctionRequestDTO(selected.productId(), durationMinutes),
                        res -> Platform.runLater(() -> {
                            showStatus(res.message(), !res.success());
                            if (res.success()) {
                                handleClearForm();
                                loadProducts();
                            }
                        }),
                        err -> Platform.runLater(() -> showStatus(err, true))
                );
            } catch (IOException e) {
                showStatus("Lỗi gửi yêu cầu mở phiên: " + e.getMessage(), true);
            }
        });
    }
}