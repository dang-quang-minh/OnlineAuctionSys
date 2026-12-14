package com.auction.app.client.controller;

import com.auction.app.client.demoData.AuctionDtoMapper;
import com.auction.app.client.demoModel.AuctionViewData;
import com.auction.app.client.network.AuctionGateway;
import com.auction.app.client.network.ClientSession;
import com.auction.app.client.view.ThemeManager;
import com.auction.app.client.view.ViewNavigator;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class MainPageController {
    private Map<String, Double> auctionPrices = Map.of();
    private boolean refreshInProgress;
    private boolean refreshRequested;
    @FXML
    private TableView<AuctionViewData> auctionTable;
    @FXML
    private TableColumn<AuctionViewData, String> actionColumn;
    @FXML
    private Label welcomeLabel;
    @FXML
    private Label messageLabel;
    @FXML
    private Label openAuctionsCountLabel;
    @FXML
    private Button manageProductsButton;
    @FXML
    private Button adminManageUsersButton;
    @FXML
    private TextField searchField;

    private List<AuctionViewData> allAuctions = List.of();

    @FXML
    private void initialize() {
        String username = AuctionGateway.getInstance().getCurrentUsername();
        String role = AuctionGateway.getInstance().getCurrentUserRole();
        if (role != null) {
            String prefix = switch (role.toUpperCase(java.util.Locale.ROOT)) {
                case "SELLER" -> "🏷 Người bán: ";
                case "ADMIN" -> "🛡 Quản trị: ";
                default -> "👤 Người mua: ";
            };
            welcomeLabel.setText(prefix + (username != null ? username : "") + " [" + role + "]");
        } else {
            welcomeLabel.setText("Dữ liệu từ máy chủ");
        }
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

        AuctionGateway.getInstance().setNewBidListener(
                bid -> javafx.application.Platform.runLater(this::refreshAuctions));
        AuctionGateway.getInstance().onAuctionEnded(
                ended -> javafx.application.Platform.runLater(this::refreshAuctions));

        String currentUserId = AuctionGateway.getInstance().getCurrentUserId();
        actionColumn.setCellFactory(column -> new TableCell<>() {
            private final Button viewButton = new Button("Xem");
            private final Button payRowButton = new Button("Thanh toán");
            private final Button cancelButton = new Button("Hủy");
            private final HBox container = new HBox(6, viewButton);

            {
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
                boolean isWinner = currentUserId != null
                        && currentUserId.equals(row.getWinnerBidderId());
                if (isFinished && isWinner) {
                    container.getChildren().add(payRowButton);
                }
                if (isAdmin) {
                    container.getChildren().add(cancelButton);
                }
                setGraphic(container);
            }
        });
        refreshAuctions();
    }

    @FXML
    private void handleRefresh(ActionEvent event) {
        refreshAuctions();
    }

    @FXML
    private void handleLogout(ActionEvent event) throws IOException {
        AuctionGateway.getInstance().disconnect();
        ViewNavigator.open("login-view.fxml", (Node) event.getSource());
    }

    @FXML
    private void handleToggleTheme(ActionEvent event) {
        com.auction.app.client.view.ThemeManager.toggleTheme(((Node) event.getSource()).getScene());
    }

    private void refreshAuctions() {
        if (refreshInProgress) {
            refreshRequested = true;
            return;
        }
        refreshInProgress = true;
        messageLabel.setText("Đang tải dữ liệu từ máy chủ...");
        AuctionGateway.getInstance().requestAuctions().whenComplete((auctions, error) ->
                javafx.application.Platform.runLater(() -> {
                    refreshInProgress = false;
                    if (error != null) {
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        messageLabel.setText("Không thể tải dữ liệu: " + cause.getMessage());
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
        filterAuctions(searchField != null ? searchField.getText() : null);
        messageLabel.setText(allAuctions.isEmpty()
                ? "Máy chủ chưa có phiên đấu giá đang hoạt động."
                : "Đang hiển thị " + allAuctions.size() + " phiên từ máy chủ.");
    }

    private void filterAuctions(String query) {
        if (query == null || query.isBlank()) {
            auctionTable.setItems(FXCollections.observableArrayList(allAuctions));
        } else {
            String lower = query.trim().toLowerCase(java.util.Locale.ROOT);
            List<AuctionViewData> filtered = allAuctions.stream()
                    .filter(a -> (a.getProductName() != null
                            && a.getProductName().toLowerCase(java.util.Locale.ROOT).contains(lower))
                            || (a.getAuctionId() != null
                            && a.getAuctionId().toLowerCase(java.util.Locale.ROOT).contains(lower))
                            || (a.getSeller() != null
                            && a.getSeller().toLowerCase(java.util.Locale.ROOT).contains(lower)))
                    .toList();
            auctionTable.setItems(FXCollections.observableArrayList(filtered));
        }
        if (openAuctionsCountLabel != null) {
            openAuctionsCountLabel.setText(String.valueOf(auctionTable.getItems().size()));
        }
    }

    @FXML
    private void handleAdminManageUsers() {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("Quản trị tài khoản");
        dialog.setHeaderText("Nhập tên đăng nhập để Khóa hoặc Mở khóa tài khoản:");
        dialog.setContentText("Tên đăng nhập:");

        dialog.showAndWait().ifPresent(username -> {
            String targetUser = username.trim();
            if (targetUser.isBlank()) {
                messageLabel.setText("Vui lòng nhập tên đăng nhập.");
                return;
            }

            Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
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
                                        () -> messageLabel.setText(res.message())),
                                err -> javafx.application.Platform.runLater(
                                        () -> messageLabel.setText("Lỗi: " + err))
                        );
                    } else if (type == unlockBtn) {
                        ClientSession.getInstance().unlockUser(
                                targetUser,
                                res -> javafx.application.Platform.runLater(
                                        () -> messageLabel.setText(res.message())),
                                err -> javafx.application.Platform.runLater(
                                        () -> messageLabel.setText("Lỗi: " + err))
                        );
                    }
                } catch (IOException e) {
                    messageLabel.setText("Lỗi kết nối: " + e.getMessage());
                }
            });
        });
    }

    private void handleCancelAuction(AuctionViewData auction) {
        if (auction == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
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
                                messageLabel.setText(res.message());
                                refreshAuctions();
                            }),
                            err -> javafx.application.Platform.runLater(
                                    () -> messageLabel.setText("Lỗi: " + err))
                    );
                } catch (IOException e) {
                    messageLabel.setText("Lỗi gửi yêu cầu hủy phiên: " + e.getMessage());
                }
            }
        });
    }

    private void showAuction(AuctionViewData auction) {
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
            messageLabel.setText("Không thể mở phòng đấu giá: " + exception.getMessage());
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
        confirm.setTitle("Xác nhận thanh toán");
        confirm.setHeaderText("Thanh toán phiên: " + auction.getAuctionId());
        confirm.setContentText("Xác nhận thanh toán cho sản phẩm \""
                + auction.getProductName() + "\"?");

        confirm.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.OK) {
                messageLabel.setText("Đang xử lý thanh toán...");
                try {
                    ClientSession.getInstance().payAuction(
                            auction.getAuctionId(),
                            res -> javafx.application.Platform.runLater(() -> {
                                messageLabel.setText(res.message());
                                refreshAuctions();
                            }),
                            err -> javafx.application.Platform.runLater(
                                    () -> messageLabel.setText("Lỗi thanh toán: " + err))
                    );
                } catch (IOException e) {
                    messageLabel.setText("Lỗi kết nối thanh toán: " + e.getMessage());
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
