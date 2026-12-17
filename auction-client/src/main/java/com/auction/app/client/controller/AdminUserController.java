package com.auction.app.client.controller;

import com.auction.app.client.network.AuctionGateway;
import com.auction.app.client.view.DialogStyler;
import com.auction.app.client.view.ViewNavigator;
import com.auction.app.common.dto.RegisterResultDTO;
import com.auction.app.common.dto.UserSummaryDTO;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionStage;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Điều khiển trang Quản lý tài khoản dành riêng cho Quản trị viên (Admin).
 */
public class AdminUserController {

    private static final String STATUS_FILTER_ALL = "Trạng thái: Tất cả";
    private static final String ROLE_FILTER_ALL = "Vai trò: Tất cả";
    private static final String FILTER_ACTIVE = "Đang hoạt động";
    private static final String FILTER_LOCKED = "Đã khóa";

    @FXML
    private TextField searchField;
    @FXML
    private ComboBox<String> statusFilterComboBox;
    @FXML
    private ComboBox<String> roleFilterComboBox;
    @FXML
    private Label summaryCountLabel;
    @FXML
    private TableView<UserSummaryDTO> userTable;
    @FXML
    private TableColumn<UserSummaryDTO, String> idColumn;
    @FXML
    private TableColumn<UserSummaryDTO, String> usernameColumn;
    @FXML
    private TableColumn<UserSummaryDTO, String> emailColumn;
    @FXML
    private TableColumn<UserSummaryDTO, String> roleColumn;
    @FXML
    private TableColumn<UserSummaryDTO, String> statusColumn;
    @FXML
    private TableColumn<UserSummaryDTO, String> actionColumn;

    private List<UserSummaryDTO> allUsers = List.of();

    @FXML
    private void initialize() {
        setupFilters();
        setupTableColumns();
        loadUsers();
    }

    // Khởi tạo các lựa chọn cho bộ lọc và gắn sự kiện tự động lọc danh sách khi người dùng thay đổi tiêu chí.
    private void setupFilters() {
        // Nạp danh sách trạng thái (Tất cả, Hoạt động, Bị khóa) và chọn mặc định mục đầu tiên.
        statusFilterComboBox.setItems(FXCollections.observableArrayList(
                STATUS_FILTER_ALL, FILTER_ACTIVE, FILTER_LOCKED));
        statusFilterComboBox.getSelectionModel().selectFirst();

        // Nạp danh sách vai trò (Tất cả, BIDDER, SELLER, ADMIN) và chọn mặc định mục đầu tiên.
        roleFilterComboBox.setItems(FXCollections.observableArrayList(
                ROLE_FILTER_ALL, "BIDDER", "SELLER", "ADMIN"));
        roleFilterComboBox.getSelectionModel().selectFirst();

        // Lắng nghe thay đổi từ ô tìm kiếm và 2 hộp lọc để cập nhật bảng dữ liệu ngay lập tức.
        searchField.textProperty().addListener((obs, oldVal, newVal) -> applyFilters());
        statusFilterComboBox.valueProperty().addListener((obs, oldVal, newVal) -> applyFilters());
        roleFilterComboBox.valueProperty().addListener((obs, oldVal, newVal) -> applyFilters());
    }

    private void setupTableColumns() {
        // Ánh xạ dữ liệu từ đối tượng UserSummaryDTO vào từng cột (ID, Username, Email, Vai trò).
        idColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().userId()));
        usernameColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().username()));
        emailColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().email()));
        roleColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().role()));

        // Căn lề nội dung và tiêu đề cho từng cột trên bảng TableView.
        idColumn.setStyle("-fx-alignment: CENTER;");
        usernameColumn.setStyle("-fx-alignment: CENTER-LEFT;");
        emailColumn.setStyle("-fx-alignment: CENTER-LEFT;");
        roleColumn.setStyle("-fx-alignment: CENTER;");
        statusColumn.setStyle("-fx-alignment: CENTER;");
        actionColumn.setStyle("-fx-alignment: CENTER;");

        // Tùy chỉnh cách hiển thị ô (CellFactory) để áp dụng căn lề và class CSS thống nhất.
        idColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER));
        usernameColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER_LEFT, "admin-text-left"));
        emailColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER_LEFT, "admin-text-left"));
        roleColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER));

        // Chuyển đổi trạng thái boolean active() thành chuỗi hiển thị trực quan cho cột Trạng thái.
        statusColumn.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().active() ? "● Hoạt động" : "🔒 Đã khóa"));

        // Tùy chỉnh giao diện từng ô trạng thái (căn giữa và tô màu theo trạng thái).
        statusColumn.setCellFactory(col -> new TableCell<>() {
            {
                setAlignment(Pos.CENTER);
            }

            // Cập nhật nội dung và màu sắc CSS cho từng ô trạng thái mỗi khi bảng vẽ lại dữ liệu.
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                // Xóa class CSS trạng thái cũ trước khi gán mới để tránh lỗi lẫn màu khi JavaFX tái sử dụng ô.
                getStyleClass().removeAll("status-active", "status-locked");
                // Nếu là dòng trống không có dữ liệu thì xóa chữ và dừng xử lý.
                if (empty || item == null) {
                    setText(null);
                    return;
                }
                setText(item);
                if (item.contains("Hoạt động")) {
                    getStyleClass().add("status-active");
                } else {
                    getStyleClass().add("status-locked");
                }
            }
        });

        String currentAdminId = AuctionGateway.getInstance().getCurrentUserId();
        actionColumn.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().userId() + ":" + cell.getValue().active()));
        actionColumn.setCellFactory(col -> new TableCell<>() {
            private final Button toggleLockButton = new Button();
            private final HBox box = new HBox(toggleLockButton);
            private final Label protectedLabel = new Label("—");

            {
                setAlignment(Pos.CENTER);
                box.setAlignment(Pos.CENTER);
                protectedLabel.getStyleClass().add("admin-protected-label");
                toggleLockButton.setMinWidth(84);
                toggleLockButton.setOnAction(event -> {
                    int index = getIndex();
                    if (index >= 0 && index < getTableView().getItems().size()) {
                        confirmAndToggleLock(getTableView().getItems().get(index));
                    }
                });
            }

            // Cập nhật giao diện cột Thao tác cho từng dòng mỗi khi bảng TableView vẽ lại dữ liệu.
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                // Ẩn thành phần đồ họa nếu dòng trống hoặc chỉ số dòng nằm ngoài danh sách dữ liệu.
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setGraphic(null);
                    return;
                }
                // Lấy dữ liệu người dùng tại dòng hiện tại và kiểm tra quyền bảo vệ (tài khoản ADMIN hoặc chính mình).
                UserSummaryDTO row = getTableView().getItems().get(getIndex());
                boolean isProtected = "ADMIN".equalsIgnoreCase(row.role())
                        || (currentAdminId != null && currentAdminId.equals(row.userId()));
                if (isProtected) {
                    setGraphic(protectedLabel);
                    return;
                }

                toggleLockButton.getStyleClass().removeAll("btn-danger", "btn-gold");
                if (row.active()) {
                    toggleLockButton.setText("Khóa");
                    toggleLockButton.getStyleClass().add("btn-danger");
                } else {
                    toggleLockButton.setText("Mở khóa");
                    toggleLockButton.getStyleClass().add("btn-gold");
                }
                setGraphic(box);
            }
        });
    }

    private static TableCell<UserSummaryDTO, String> alignedTextCell(Pos alignment, String... styleClasses) {
        return new TableCell<>() {
            {
                setAlignment(alignment);
                getStyleClass().addAll(styleClasses);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
            }
        };
    }

    // Gửi yêu cầu bất đồng bộ lên Server để lấy toàn bộ danh sách tài khoản người dùng.
    private void loadUsers() {
        AuctionGateway.getInstance().requestUsers("").whenComplete((users, error) ->
                // Đưa kết quả về luồng giao diện JavaFX (UI Thread) để cập nhật màn hình an toàn.
                Platform.runLater(() -> {
                    // Nếu xảy ra lỗi mạng hoặc Server từ chối, trích xuất nguyên nhân gốc và hiện hộp thoại thông báo.
                    if (error != null) {
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        showMessageDialog("Không thể tải danh sách tài khoản",
                                cause.getMessage() == null ? "Đã xảy ra lỗi kết nối." : cause.getMessage());
                        return;
                    }
                    // Lưu danh sách tài khoản vừa tải về và áp dụng bộ lọc tìm kiếm/vai trò hiện tại lên bảng.
                    this.allUsers = users != null ? users : List.of();
                    applyFilters();
                }));
    }

    // Lọc danh sách tài khoản trực tiếp trên bộ nhớ (Client-side) theo từ khóa, trạng thái và vai trò.
    private void applyFilters() {
        // Chuẩn hóa từ khóa tìm kiếm để so sánh không phân biệt hoa/thường.
        String keyword = searchField.getText() == null
                ? ""
                : searchField.getText().trim().toLowerCase(Locale.ROOT);
        String statusFilter = statusFilterComboBox.getValue();
        String roleFilter = roleFilterComboBox.getValue();

        // Dùng Java Stream kết hợp 3 điều kiện lọc liên tiếp:
        List<UserSummaryDTO> filtered = allUsers.stream()
                // 1. Lọc theo từ khóa khớp với ID, tên đăng nhập hoặc email.
                .filter(u -> keyword.isEmpty()
                        || u.userId().toLowerCase(Locale.ROOT).contains(keyword)
                        || u.username().toLowerCase(Locale.ROOT).contains(keyword)
                        || u.email().toLowerCase(Locale.ROOT).contains(keyword))

                // 2. Lọc theo trạng thái hoạt động (Tất cả / Đang hoạt động / Đã khóa).
                .filter(u -> STATUS_FILTER_ALL.equals(statusFilter)
                        || (FILTER_ACTIVE.equals(statusFilter) && u.active())
                        || (FILTER_LOCKED.equals(statusFilter) && !u.active()))

                // 3. Lọc theo vai trò (Tất cả / BUYER / SELLER / ADMIN).
                .filter(u -> ROLE_FILTER_ALL.equals(roleFilter)
                        || roleFilter.equalsIgnoreCase(u.role()))
                .toList();

        // Cập nhật danh sách đã lọc lên bảng TableView và hiển thị số lượng kết quả tương ứng.
        userTable.setItems(FXCollections.observableArrayList(filtered));
        summaryCountLabel.setText("Hiển thị: " + filtered.size() + " / " + allUsers.size() + " tài khoản");
    }

    // Hiển thị hộp thoại xác nhận và gửi lệnh khóa/mở khóa tài khoản người dùng lên Server.
    private void confirmAndToggleLock(UserSummaryDTO user) {
        if (user == null) {
            return;
        }
        // Xác định hành động dựa trên trạng thái hiện tại: đang hoạt động -> Khóa, đang bị khóa -> Mở khóa.
        boolean willLock = user.active();
        String actionName = willLock ? "Khóa" : "Mở khóa";

        // Khởi tạo hộp thoại xác nhận tùy chỉnh và áp dụng theme đồng bộ với giao diện hiện tại.
        ButtonType cancelButton = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirmButton = new ButtonType(actionName, ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> confirm = new Dialog<>();
        DialogStyler.apply(confirm, userTable);
        confirm.getDialogPane().getStyleClass().add("admin-confirm-dialog");
        confirm.setTitle(actionName + " tài khoản");
        confirm.setHeaderText(actionName + " tài khoản?");

        // Tạo nội dung cảnh báo chi tiết hệ quả của việc khóa hoặc mở khóa tài khoản.
        Label accountLabel = new Label(user.username() + "  ·  " + user.userId());
        accountLabel.getStyleClass().add("admin-confirm-account");
        Label messageLabel = new Label(willLock
                ? "Tài khoản sẽ không thể đăng nhập hoặc tham gia đặt giá."
                : "Tài khoản sẽ được phép đăng nhập và hoạt động trở lại.");
        messageLabel.setWrapText(true);
        VBox content = new VBox(10, accountLabel, messageLabel);
        content.getStyleClass().add("admin-confirm-content");
        confirm.getDialogPane().setContent(content);

        // Gắn nút Hủy / Xác nhận, đổi màu nút (đỏ cảnh báo nếu Khóa, vàng nếu Mở khóa) và đặt làm nút mặc định (Enter).
        confirm.getDialogPane().getButtonTypes().setAll(cancelButton, confirmButton);
        Node confirmNode = confirm.getDialogPane().lookupButton(confirmButton);
        confirmNode.getStyleClass().add(willLock
                ? "admin-confirm-destructive" : "admin-confirm-primary");
        ((Button) confirmNode).setDefaultButton(true);

        // Chờ Admin bấm xác nhận, sau đó gọi API bất đồng bộ tương ứng qua AuctionGateway.
        confirm.showAndWait().filter(confirmButton::equals).ifPresent(ignored -> {
            CompletionStage<RegisterResultDTO> actionStage = willLock
                    ? AuctionGateway.getInstance().lockUser(user.userId())
                    : AuctionGateway.getInstance().unlockUser(user.userId());

            // Xử lý kết quả trả về từ Server trên luồng giao diện JavaFX: tải lại bảng nếu thành công hoặc báo lỗi.
            actionStage.whenComplete((result, error) -> Platform.runLater(() -> {
                if (error != null) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    showMessageDialog("Không thể " + actionName.toLowerCase(Locale.ROOT) + " tài khoản",
                            cause.getMessage() == null ? "Đã xảy ra lỗi kết nối." : cause.getMessage());
                    return;
                }
                if (result.success()) {
                    loadUsers();
                } else {
                    showMessageDialog(actionName + " tài khoản không thành công", result.message());
                }
            }));
        });
    }

    // Hiển thị hộp thoại thông báo (lỗi kết nối hoặc kết quả thao tác) theo giao diện đồng bộ của ứng dụng.
    private void showMessageDialog(String title, String message) {
        // Khởi tạo hộp thoại với nút "Đóng" và áp dụng theme (Dark/Light) đang dùng từ userTable.
        ButtonType closeButton = new ButtonType("Đóng", ButtonBar.ButtonData.CANCEL_CLOSE);
        Dialog<ButtonType> dialog = new Dialog<>();
        DialogStyler.apply(dialog, userTable);
        dialog.getDialogPane().getStyleClass().add("admin-confirm-dialog");
        dialog.setTitle(title);
        dialog.setHeaderText(title);

        // Tạo nội dung thông báo tự động xuống dòng (wrapText) để tránh bị cắt chữ khi lỗi dài.
        Label messageLabel = new Label(message);
        messageLabel.setWrapText(true);
        VBox content = new VBox(messageLabel);
        content.getStyleClass().add("admin-confirm-content");
        dialog.getDialogPane().setContent(content);

        // Gắn nút đóng và hiển thị hộp thoại dạng chặn (modal) cho đến khi người dùng bấm đóng.
        dialog.getDialogPane().getButtonTypes().setAll(closeButton);
        dialog.showAndWait();
    }

    @FXML
    private void handleRefresh(ActionEvent event) {
        loadUsers();
    }

    @FXML
    private void handleBack(ActionEvent event) throws IOException {
        ViewNavigator.open("main-page.fxml", (Node) event.getSource());
    }
}