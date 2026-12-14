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

    private void setupFilters() {
        statusFilterComboBox.setItems(FXCollections.observableArrayList(
                STATUS_FILTER_ALL, FILTER_ACTIVE, FILTER_LOCKED));
        statusFilterComboBox.getSelectionModel().selectFirst();

        roleFilterComboBox.setItems(FXCollections.observableArrayList(
                ROLE_FILTER_ALL, "BIDDER", "SELLER", "ADMIN"));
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
        idColumn.setStyle("-fx-alignment: CENTER;");
        usernameColumn.setStyle("-fx-alignment: CENTER-LEFT;");
        emailColumn.setStyle("-fx-alignment: CENTER-LEFT;");
        roleColumn.setStyle("-fx-alignment: CENTER;");
        statusColumn.setStyle("-fx-alignment: CENTER;");
        actionColumn.setStyle("-fx-alignment: CENTER;");
        idColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER));
        usernameColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER_LEFT, "admin-text-left"));
        emailColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER_LEFT, "admin-text-left"));
        roleColumn.setCellFactory(column -> alignedTextCell(Pos.CENTER));

        statusColumn.setCellValueFactory(cell -> new SimpleStringProperty(
                cell.getValue().active() ? "● Hoạt động" : "🔒 Đã khóa"));
        statusColumn.setCellFactory(col -> new TableCell<>() {
            {
                setAlignment(Pos.CENTER);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("status-active", "status-locked");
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

    private void loadUsers() {
        AuctionGateway.getInstance().requestUsers("").whenComplete((users, error) ->
                Platform.runLater(() -> {
                    if (error != null) {
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        showMessageDialog("Không thể tải danh sách tài khoản",
                                cause.getMessage() == null ? "Đã xảy ra lỗi kết nối." : cause.getMessage());
                        return;
                    }
                    this.allUsers = users != null ? users : List.of();
                    applyFilters();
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
                .filter(u -> STATUS_FILTER_ALL.equals(statusFilter)
                        || (FILTER_ACTIVE.equals(statusFilter) && u.active())
                        || (FILTER_LOCKED.equals(statusFilter) && !u.active()))
                .filter(u -> ROLE_FILTER_ALL.equals(roleFilter)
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
        ButtonType cancelButton = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirmButton = new ButtonType(actionName, ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> confirm = new Dialog<>();
        DialogStyler.apply(confirm, userTable);
        confirm.getDialogPane().getStyleClass().add("admin-confirm-dialog");
        confirm.setTitle(actionName + " tài khoản");
        confirm.setHeaderText(actionName + " tài khoản?");
        Label accountLabel = new Label(user.username() + "  ·  " + user.userId());
        accountLabel.getStyleClass().add("admin-confirm-account");
        Label messageLabel = new Label(willLock
                ? "Tài khoản sẽ không thể đăng nhập hoặc tham gia đặt giá."
                : "Tài khoản sẽ được phép đăng nhập và hoạt động trở lại.");
        messageLabel.setWrapText(true);
        VBox content = new VBox(10, accountLabel, messageLabel);
        content.getStyleClass().add("admin-confirm-content");
        confirm.getDialogPane().setContent(content);
        confirm.getDialogPane().getButtonTypes().setAll(cancelButton, confirmButton);
        Node confirmNode = confirm.getDialogPane().lookupButton(confirmButton);
        confirmNode.getStyleClass().add(willLock
                ? "admin-confirm-destructive" : "admin-confirm-primary");
        ((Button) confirmNode).setDefaultButton(true);

        confirm.showAndWait().filter(confirmButton::equals).ifPresent(ignored -> {
            CompletionStage<RegisterResultDTO> actionStage = willLock
                    ? AuctionGateway.getInstance().lockUser(user.userId())
                    : AuctionGateway.getInstance().unlockUser(user.userId());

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

    private void showMessageDialog(String title, String message) {
        ButtonType closeButton = new ButtonType("Đóng", ButtonBar.ButtonData.CANCEL_CLOSE);
        Dialog<ButtonType> dialog = new Dialog<>();
        DialogStyler.apply(dialog, userTable);
        dialog.getDialogPane().getStyleClass().add("admin-confirm-dialog");
        dialog.setTitle(title);
        dialog.setHeaderText(title);
        Label messageLabel = new Label(message);
        messageLabel.setWrapText(true);
        VBox content = new VBox(messageLabel);
        content.getStyleClass().add("admin-confirm-content");
        dialog.getDialogPane().setContent(content);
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