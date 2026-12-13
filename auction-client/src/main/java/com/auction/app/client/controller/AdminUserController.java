package com.auction.app.client.controller;

import com.auction.app.client.network.AuctionGateway;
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
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

/**
 * Điều khiển trang Quản lý tài khoản dành riêng cho Quản trị viên (Admin).
 */
public class AdminUserController {

    private static final String FILTER_ALL = "Tất cả";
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
    @FXML
    private Label statusLabel;

    private List<UserSummaryDTO> allUsers = List.of();

    @FXML
    private void initialize() {
        setupFilters();
        setupTableColumns();
        loadUsers();
    }

    private void setupFilters() {
        statusFilterComboBox.setItems(FXCollections.observableArrayList(
                FILTER_ALL, FILTER_ACTIVE, FILTER_LOCKED));
        statusFilterComboBox.getSelectionModel().selectFirst();

        roleFilterComboBox.setItems(FXCollections.observableArrayList(
                FILTER_ALL, "BIDDER", "SELLER", "ADMIN"));
        roleFilterComboBox.getSelectionModel().selectFirst();

        searchField.textProperty().addListener((obs, oldVal, newVal) -> applyFilters());
        statusFilterComboBox.valueProperty().addListener((obs, oldVal, newVal) -> applyFilters());
        roleFilterComboBox.valueProperty().addListener((obs, oldVal, newVal) -> applyFilters());
    }

    private void setupTableColumns() {
        idColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().userId()));
        usernameColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().username()));
        emailColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().email()));
        roleColumn.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().role()));

        statusColumn.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().active() ? "● Hoạt động" : "🔒 Đã khóa"));
        statusColumn.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                    return;
                }
                setText(item);
                if (item.contains("Hoạt động")) {
                    setStyle("-fx-text-fill: #16a34a; -fx-font-weight: bold;");
                } else {
                    setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold;");
                }
            }
        });

        String currentAdminId = AuctionGateway.getInstance().getCurrentUserId();
        actionColumn.setCellFactory(col -> new TableCell<>() {
            private final Button toggleLockButton = new Button();
            private final HBox box = new HBox(toggleLockButton);

            {
                toggleLockButton.setOnAction(event -> {
                    UserSummaryDTO selected = getTableView().getItems().get(getIndex());
                    confirmAndToggleLock(selected);
                });
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setGraphic(null);
                    return;
                }
                UserSummaryDTO row = getTableView().getItems().get(getIndex());
                boolean isProtected = "ADMIN".equalsIgnoreCase(row.role())
                        || (currentAdminId != null && currentAdminId.equals(row.userId()));
                if (isProtected) {
                    setGraphic(null);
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

    private void loadUsers() {
        statusLabel.setText("Đang tải danh sách tài khoản...");
        AuctionGateway.getInstance().requestUsers("").whenComplete((users, error) ->
                Platform.runLater(() -> {
                    if (error != null) {
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        statusLabel.setText("Lỗi tải danh sách tài khoản: " + cause.getMessage());
                        return;
                    }
                    this.allUsers = users != null ? users : List.of();
                    applyFilters();
                    statusLabel.setText("Đã tải " + allUsers.size() + " tài khoản từ máy chủ.");
                }));
    }

    private void applyFilters() {
        String keyword = searchField.getText() == null
                ? ""
                : searchField.getText().trim().toLowerCase(Locale.ROOT);
        String statusFilter = statusFilterComboBox.getValue();
        String roleFilter = roleFilterComboBox.getValue();

        List<UserSummaryDTO> filtered = allUsers.stream()
                .filter(u -> keyword.isEmpty()
                        || u.userId().toLowerCase(Locale.ROOT).contains(keyword)
                        || u.username().toLowerCase(Locale.ROOT).contains(keyword)
                        || u.email().toLowerCase(Locale.ROOT).contains(keyword))
                .filter(u -> FILTER_ALL.equals(statusFilter)
                        || (FILTER_ACTIVE.equals(statusFilter) && u.active())
                        || (FILTER_LOCKED.equals(statusFilter) && !u.active()))
                .filter(u -> FILTER_ALL.equals(roleFilter)
                        || roleFilter.equalsIgnoreCase(u.role()))
                .toList();

        userTable.setItems(FXCollections.observableArrayList(filtered));
        summaryCountLabel.setText("Hiển thị: " + filtered.size() + " / " + allUsers.size() + " tài khoản");
    }

    private void confirmAndToggleLock(UserSummaryDTO user) {
        if (user == null) {
            return;
        }
        boolean willLock = user.active();
        String actionName = willLock ? "Khóa" : "Mở khóa";

        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle(actionName + " tài khoản");
        confirm.setHeaderText(actionName + " tài khoản: " + user.username() + " (" + user.userId() + ")");
        confirm.setContentText(willLock
                ? "Tài khoản bị khóa sẽ không thể đăng nhập hoặc đặt giá. Bạn chắc chắn muốn khóa?"
                : "Khôi phục quyền đăng nhập và hoạt động cho tài khoản này?");

        confirm.showAndWait().ifPresent(btn -> {
            if (btn != ButtonType.OK) {
                return;
            }
            statusLabel.setText("Đang xử lý yêu cầu " + actionName.toLowerCase(Locale.ROOT) + "...");
            CompletionStage<RegisterResultDTO> actionStage = willLock
                    ? AuctionGateway.getInstance().lockUser(user.userId())
                    : AuctionGateway.getInstance().unlockUser(user.userId());

            actionStage.whenComplete((result, error) -> Platform.runLater(() -> {
                if (error != null) {
                    Throwable cause = error.getCause() == null ? error : error.getCause();
                    statusLabel.setText("Lỗi thao tác: " + cause.getMessage());
                    return;
                }
                statusLabel.setText(result.message());
                if (result.success()) {
                    loadUsers();
                }
            }));
        });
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