package com.auction.app.client.controller;

import com.auction.app.client.demoData.AuctionDtoMapper;
import com.auction.app.client.demoModel.AuctionViewData;
import com.auction.app.client.network.AuctionGateway;
import com.auction.app.client.network.ClientSession;
import com.auction.app.client.view.ThemeManager;
import com.auction.app.client.view.DialogStyler;
import com.auction.app.client.view.ViewNavigator;
import javafx.animation.PauseTransition;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class MainPageController {
    private enum AuctionFilter {
        ALL,
        LIVE,
        ENDED
    }

    private Map<String, Double> auctionPrices = Map.of();
    private boolean refreshInProgress;
    private boolean refreshRequested;
    private AuctionFilter activeFilter = AuctionFilter.ALL;
    private PauseTransition toastTimer;
    @FXML
    private TableView<AuctionViewData> auctionTable;
    @FXML
    private TableColumn<AuctionViewData, String> actionColumn;
    @FXML
    private TableColumn<AuctionViewData, String> productColumn;
    @FXML
    private TableColumn<AuctionViewData, String> statusColumn;
    @FXML
    private Label welcomeLabel;
    @FXML
    private Label messageLabel;
    @FXML
    private Button themeToggleButton;
    @FXML
    private Button allAuctionsTab;
    @FXML
    private Button liveAuctionsTab;
    @FXML
    private Button endedAuctionsTab;
    @FXML
    private Button manageProductsButton;
    @FXML
    private Button adminManageUsersButton;
    @FXML
    private TextField searchField;

    private List<AuctionViewData> allAuctions = List.of();

    @FXML
    private void initialize() {
        updateThemeToggleIcon();
        String username = AuctionGateway.getInstance().getCurrentUsername();
        String role = AuctionGateway.getInstance().getCurrentUserRole();
        if (role != null) {
            String prefix = switch (role.toUpperCase(java.util.Locale.ROOT)) {
                case "SELLER" -> "🏷 ";
                case "ADMIN" -> "🛡 ";
                default -> "👤 ";
            };
            welcomeLabel.setText(prefix + (username != null ? username : "")
                    + " · " + role.toLowerCase(java.util.Locale.ROOT));
        } else {
            welcomeLabel.setText("Dữ liệu từ máy chủ");
        }
        toastTimer = new PauseTransition(Duration.seconds(3));
        toastTimer.setOnFinished(event -> {
            messageLabel.setVisible(false);
            messageLabel.setManaged(false);
        });
        boolean isSeller = "SELLER".equalsIgnoreCase(role);
        if (manageProductsButton != null) {
            manageProductsButton.setVisible(isSeller);
            manageProductsButton.setManaged(isSeller);
        }

        boolean isAdmin = "ADMIN".equalsIgnoreCase(role);
        if (adminManageUsersButton != null) {
            adminManageUsersButton.setVisible(isAdmin);
            adminManageUsersButton.setManaged(isAdmin);
        }

        if (searchField != null) {
            searchField.textProperty().addListener((obs, oldVal, newVal) -> filterAuctions(newVal));
        }

        auctionTable.getColumns().get(0).setStyle("-fx-alignment: CENTER-LEFT;");
        auctionTable.getColumns().get(1).setStyle("-fx-alignment: CENTER;");
        auctionTable.getColumns().get(2).setStyle("-fx-alignment: CENTER;");
        auctionTable.getColumns().get(3).setStyle("-fx-alignment: CENTER;");
        statusColumn.setStyle("-fx-alignment: CENTER;");
        actionColumn.setStyle("-fx-alignment: CENTER;");

        Label productHeading = new Label("SẢN PHẨM");
        productHeading.getStyleClass().add("table-column-heading");
        productHeading.setAlignment(Pos.CENTER_LEFT);
        productHeading.setMaxWidth(Double.MAX_VALUE);
        productHeading.prefWidthProperty().bind(productColumn.widthProperty().subtract(32));
        productColumn.setGraphic(productHeading);
        productColumn.setText(null);

        Rectangle tableClip = new Rectangle();
        tableClip.widthProperty().bind(auctionTable.widthProperty());
        tableClip.heightProperty().bind(auctionTable.heightProperty());
        tableClip.setArcWidth(36);
        tableClip.setArcHeight(36);
        auctionTable.setClip(tableClip);

        productColumn.setCellFactory(column -> new TableCell<>() {
            private final Label nameLabel = new Label();
            private final Label idLabel = new Label();
            private final VBox content = new VBox(6, nameLabel, idLabel);

            {
                nameLabel.getStyleClass().add("auction-product-name");
                nameLabel.setMaxWidth(Double.MAX_VALUE);
                nameLabel.setTextOverrun(OverrunStyle.ELLIPSIS);
                idLabel.getStyleClass().add("auction-product-id");
                setAlignment(Pos.CENTER_LEFT);
                setPadding(new Insets(8, 16, 8, 16));
            }

            @Override
            protected void updateItem(String productName, boolean empty) {
                super.updateItem(productName, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                AuctionViewData row = getTableView().getItems().get(getIndex());
                nameLabel.setText(productName);
                idLabel.setText("#" + row.getAuctionId());
                setText(null);
                setGraphic(content);
            }
        });

        statusColumn.setCellFactory(column -> new TableCell<>() {
            private final Label badge = new Label();

            {
                badge.getStyleClass().add("auction-status-badge");
                setAlignment(Pos.CENTER);
            }

            @Override
            protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                badge.getStyleClass().removeAll("status-live", "status-ended");
                if (isLiveStatus(status)) {
                    badge.setText("Đang diễn ra");
                    badge.getStyleClass().add("status-live");
                } else {
                    badge.setText("Đã kết thúc");
                    badge.getStyleClass().add("status-ended");
                }
                setText(null);
                setGraphic(badge);
            }
        });

        AuctionGateway.getInstance().setNewBidListener(
                bid -> javafx.application.Platform.runLater(this::refreshAuctions));
        AuctionGateway.getInstance().onAuctionEnded(
                ended -> javafx.application.Platform.runLater(this::refreshAuctions));
        AuctionGateway.getInstance().onAuctionListRefresh(
                () -> javafx.application.Platform.runLater(this::refreshAuctions));

        String currentUserId = AuctionGateway.getInstance().getCurrentUserId();
        actionColumn.setCellFactory(column -> new TableCell<>() {
            private final Button viewButton = new Button("Xem");
            private final Button payRowButton = new Button("Thanh toán");
            private final Button cancelButton = new Button("Hủy");
            private final HBox container = new HBox(8, viewButton);

            {
                container.setAlignment(Pos.CENTER);
                container.setMaxWidth(Double.MAX_VALUE);
                setAlignment(Pos.CENTER);
                viewButton.setMinWidth(64);
                payRowButton.setMinWidth(78);
                cancelButton.setMinWidth(64);
                viewButton.getStyleClass().add("btn-action-table");
                viewButton.setOnAction(event -> showAuction(getTableView()
                        .getItems().get(getIndex())));

                payRowButton.getStyleClass().add("btn-action-table");
                payRowButton.setOnAction(event -> confirmAndPay(
                        getTableView().getItems().get(getIndex())));

                cancelButton.getStyleClass().add("btn-logout");
                cancelButton.setOnAction(event -> {
                    AuctionViewData selected = getTableView().getItems().get(getIndex());
                    handleCancelAuction(selected);
                });
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setGraphic(null);
                    return;
                }
                AuctionViewData row = getTableView().getItems().get(getIndex());
                container.getChildren().setAll(viewButton);

                String status = row.getStatus() != null ? row.getStatus().trim() : "";
                boolean isFinished = "FINISHED".equalsIgnoreCase(status)
                        || "ĐÃ KẾT THÚC".equalsIgnoreCase(status);
                viewButton.setDisable(false);
                viewButton.setText("Xem");
                boolean isWinner = currentUserId != null
                        && currentUserId.equals(row.getWinnerBidderId());
                if (isFinished && isWinner) {
                    container.getChildren().add(payRowButton);
                }
                if (isAdmin) {
                    if (!isEndedStatus(status)) {
                        container.getChildren().add(cancelButton);
                    }
                }
                setGraphic(container);
            }
        });
        setActiveFilter(AuctionFilter.ALL);
        refreshAuctions();
    }

    @FXML
    private void handleRefresh(ActionEvent event) {
        showMessage("Đang làm mới danh sách...");
        refreshAuctions();
    }

    @FXML
    private void showAllAuctions() {
        setActiveFilter(AuctionFilter.ALL);
    }

    @FXML
    private void showLiveAuctions() {
        setActiveFilter(AuctionFilter.LIVE);
    }

    @FXML
    private void showEndedAuctions() {
        setActiveFilter(AuctionFilter.ENDED);
    }

    private void setActiveFilter(AuctionFilter filter) {
        activeFilter = filter;
        allAuctionsTab.getStyleClass().remove("active");
        liveAuctionsTab.getStyleClass().remove("active");
        endedAuctionsTab.getStyleClass().remove("active");
        switch (filter) {
            case ALL -> allAuctionsTab.getStyleClass().add("active");
            case LIVE -> liveAuctionsTab.getStyleClass().add("active");
            case ENDED -> endedAuctionsTab.getStyleClass().add("active");
        }
        filterAuctions(searchField.getText());
    }

    @FXML
    private void handleLogout(ActionEvent event) throws IOException {
        AuctionGateway.getInstance().disconnect();
        ViewNavigator.open("login-view.fxml", (Node) event.getSource());
    }

    @FXML
    private void handleToggleTheme(ActionEvent event) {
        com.auction.app.client.view.ThemeManager.toggleTheme(((Node) event.getSource()).getScene());
        updateThemeToggleIcon();
    }

    private void updateThemeToggleIcon() {
        if (themeToggleButton != null) {
            themeToggleButton.setText(
                    com.auction.app.client.view.ThemeManager.isDarkMode() ? "☾" : "☼");
        }
    }

    private void refreshAuctions() {
        if (refreshInProgress) {
            refreshRequested = true;
            return;
        }
        refreshInProgress = true;
        AuctionGateway.getInstance().requestAuctions().whenComplete((auctions, error) ->
                javafx.application.Platform.runLater(() -> {
                    refreshInProgress = false;
                    if (error != null) {
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        showMessage("Không thể tải dữ liệu: " + cause.getMessage());
                    } else {
                        auctionPrices = auctions.stream().collect(Collectors.toMap(
                                auction -> auction.auctionId(),
                                auction -> auction.currentPrice(),
                                (first, second) -> second));
                        showAuctions(AuctionDtoMapper.toViewData(auctions));
                    }
                    if (refreshRequested) {
                        refreshRequested = false;
                        refreshAuctions();
                    }
                }));
    }

    private void showAuctions(List<AuctionViewData> auctions) {
        this.allAuctions = auctions != null ? auctions : List.of();
        updateFilterCounts();
        filterAuctions(searchField != null ? searchField.getText() : null);
    }

    private void filterAuctions(String query) {
        String lower = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        List<AuctionViewData> filtered = allAuctions.stream()
                .filter(auction -> switch (activeFilter) {
                    case ALL -> true;
                    case LIVE -> isLiveStatus(auction.getStatus());
                    case ENDED -> isEndedStatus(auction.getStatus());
                })
                .filter(auction -> lower.isEmpty()
                        || (auction.getProductName() != null
                        && auction.getProductName().toLowerCase(java.util.Locale.ROOT).contains(lower))
                        || (auction.getAuctionId() != null
                        && auction.getAuctionId().toLowerCase(java.util.Locale.ROOT).contains(lower))
                        || (auction.getSeller() != null
                        && auction.getSeller().toLowerCase(java.util.Locale.ROOT).contains(lower)))
                .toList();
        auctionTable.setItems(FXCollections.observableArrayList(filtered));
    }

    private void updateFilterCounts() {
        long liveCount = allAuctions.stream()
                .filter(auction -> isLiveStatus(auction.getStatus()))
                .count();
        long endedCount = allAuctions.stream()
                .filter(auction -> isEndedStatus(auction.getStatus()))
                .count();
        allAuctionsTab.setText("Tất cả (" + allAuctions.size() + ")");
        liveAuctionsTab.setText("Đang diễn ra (" + liveCount + ")");
        endedAuctionsTab.setText("Đã kết thúc (" + endedCount + ")");
    }

    private static boolean isLiveStatus(String status) {
        return "MỞ".equalsIgnoreCase(status) || "ĐANG DIỄN RA".equalsIgnoreCase(status)
                || "OPEN".equalsIgnoreCase(status) || "RUNNING".equalsIgnoreCase(status);
    }

    private static boolean isEndedStatus(String status) {
        return "ĐÃ KẾT THÚC".equalsIgnoreCase(status)
                || "ĐÃ THANH TOÁN".equalsIgnoreCase(status)
                || "ĐÃ HỦY".equalsIgnoreCase(status)
                || "FINISHED".equalsIgnoreCase(status)
                || "PAID".equalsIgnoreCase(status)
                || "CANCELED".equalsIgnoreCase(status);
    }

    private void showMessage(String message) {
        if (messageLabel == null) {
            return;
        }
        messageLabel.setText(message);
        messageLabel.setPrefWidth(420);
        messageLabel.setMaxWidth(520);
        messageLabel.getStyleClass().removeAll("toast-error", "toast-success");
        if (message.startsWith("Lỗi") || message.startsWith("Không thể")
                || message.startsWith("Vui lòng")) {
            messageLabel.getStyleClass().add("toast-error");
        } else {
            messageLabel.getStyleClass().add("toast-success");
        }
        messageLabel.setManaged(true);
        messageLabel.setVisible(true);
        if (toastTimer != null) {
            toastTimer.playFromStart();
        }
    }

    @FXML
    private void handleAdminManageUsers() {
        TextInputDialog dialog = new TextInputDialog();
        DialogStyler.apply(dialog, adminManageUsersButton);
        dialog.setTitle("Quản trị tài khoản");
        dialog.setHeaderText("Nhập tên đăng nhập để Khóa hoặc Mở khóa tài khoản:");
        dialog.setContentText("Tên đăng nhập:");

        dialog.showAndWait().ifPresent(username -> {
            String targetUser = username.trim();
            if (targetUser.isBlank()) {
                showMessage("Vui lòng nhập tên đăng nhập.");
                return;
            }

            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
            DialogStyler.apply(alert, adminManageUsersButton);
            alert.setTitle("Thao tác quản trị");
            alert.setHeaderText("Chọn thao tác cho tài khoản: " + targetUser);
            ButtonType lockBtn = new ButtonType("Khóa tài khoản");
            ButtonType unlockBtn = new ButtonType("Mở khóa tài khoản");
            ButtonType cancelBtn = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
            alert.getButtonTypes().setAll(lockBtn, unlockBtn, cancelBtn);

            alert.showAndWait().ifPresent(type -> {
                try {
                    if (type == lockBtn) {
                        ClientSession.getInstance().lockUser(
                                targetUser,
                                res -> javafx.application.Platform.runLater(
                                        () -> showMessage(res.message())),
                                err -> javafx.application.Platform.runLater(
                                        () -> showMessage("Lỗi: " + err))
                        );
                    } else if (type == unlockBtn) {
                        ClientSession.getInstance().unlockUser(
                                targetUser,
                                res -> javafx.application.Platform.runLater(
                                        () -> showMessage(res.message())),
                                err -> javafx.application.Platform.runLater(
                                        () -> showMessage("Lỗi: " + err))
                        );
                    }
                } catch (IOException e) {
                    showMessage("Lỗi kết nối: " + e.getMessage());
                }
            });
        });
    }

    private void handleCancelAuction(AuctionViewData auction) {
        if (auction == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        DialogStyler.apply(confirm, auctionTable);
        confirm.setTitle("Hủy phiên đấu giá");
        confirm.setHeaderText("Xác nhận hủy phiên: " + auction.getAuctionId());
        confirm.setContentText("Bạn có chắc chắn muốn hủy phiên đấu giá cho sản phẩm \""
                + auction.getProductName() + "\" không?");

        confirm.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.OK) {
                try {
                    ClientSession.getInstance().cancelAuction(
                            auction.getAuctionId(),
                            res -> javafx.application.Platform.runLater(() -> {
                                showMessage(res.success()
                                        ? "Đã hủy phiên đấu giá thành công."
                                        : res.message());
                            }),
                            err -> javafx.application.Platform.runLater(
                                    () -> showMessage("Lỗi: " + err))
                    );
                } catch (IOException e) {
                    showMessage("Lỗi gửi yêu cầu hủy phiên: " + e.getMessage());
                }
            }
        });
    }

    private void showAuction(AuctionViewData auction) {
        if (auction == null) {
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource(
                    "/com/auction/app/client/view/auction-room.fxml"));
            Parent room = loader.load();
            AuctionRoomController controller = loader.getController();
            controller.openAuction(auction, auctionPrices.getOrDefault(
                    auction.getAuctionId(), Double.NEGATIVE_INFINITY));
            Stage stage = (Stage) auctionTable.getScene().getWindow();
            Scene scene = new Scene(room);
            ThemeManager.applyCurrentTheme(scene);
            stage.setScene(scene);
        } catch (IOException exception) {
            showMessage("Không thể mở phòng đấu giá: " + exception.getMessage());
        }
    }

    /**
     * Xác nhận và thực hiện thanh toán cho phiên đấu giá mà người dùng hiện tại đã thắng.
     *
     * <p>Hiển thị hộp thoại xác nhận thông tin sản phẩm và giá trúng thầu; nếu người dùng
     * đồng ý, gửi yêu cầu thanh toán tới máy chủ, thông báo kết quả và làm mới danh sách phiên.</p>
     *
     * @param auction dữ liệu hiển thị của phiên đấu giá cần thanh toán
     */
    private void confirmAndPay(AuctionViewData auction) {
        if (auction == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        DialogStyler.apply(confirm, auctionTable);
        confirm.setTitle("Xác nhận thanh toán");
        confirm.setHeaderText("Thanh toán phiên: " + auction.getAuctionId());
        confirm.setContentText("Xác nhận thanh toán cho sản phẩm \""
                + auction.getProductName() + "\"?");

        confirm.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.OK) {
                showMessage("Đang xử lý thanh toán...");
                try {
                    ClientSession.getInstance().payAuction(
                            auction.getAuctionId(),
                            res -> javafx.application.Platform.runLater(() -> {
                                showMessage(res.message());
                                refreshAuctions();
                            }),
                            err -> javafx.application.Platform.runLater(
                                    () -> showMessage("Lỗi thanh toán: " + err))
                    );
                } catch (IOException e) {
                    showMessage("Lỗi kết nối thanh toán: " + e.getMessage());
                }
            }
        });
    }

    @FXML
    private void handleOpenSellerProducts(ActionEvent event) throws IOException {
        ViewNavigator.open("seller-product-view.fxml", (Node) event.getSource());
    }

    @FXML
    private void handleAdminManageUsers(ActionEvent event) throws IOException {
        ViewNavigator.open("admin-users-view.fxml", (Node) event.getSource());
    }
}
