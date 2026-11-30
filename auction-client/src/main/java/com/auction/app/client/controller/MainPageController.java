package com.auction.app.client.controller;

import com.auction.app.client.demoData.AuctionDtoMapper;
import com.auction.app.client.demoModel.AuctionViewData;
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
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Stage;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class MainPageController {
    private Map<String, Double> auctionPrices = Map.of();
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

        AuctionGateway.getInstance().setNewBidListener(
                bid -> javafx.application.Platform.runLater(this::refreshAuctions));
        actionColumn.setCellFactory(column -> new TableCell<>() {
            private final Button viewButton = new Button("Xem");

            {
                viewButton.getStyleClass().add("btn-action-table");
                viewButton.setOnAction(event -> showAuction(getTableView()
                        .getItems().get(getIndex())));
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setGraphic(empty ? null : viewButton);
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
        messageLabel.setText("Đang tải dữ liệu từ máy chủ...");
        try {
            ClientSession.getInstance().requestAuctions(
                    auctions -> javafx.application.Platform.runLater(
                            () -> {
                                auctionPrices = auctions.stream().collect(Collectors.toMap(
                                        auction -> auction.auctionId(),
                                        auction -> auction.currentPrice(),
                                        (first, second) -> second));
                                showAuctions(AuctionDtoMapper.toViewData(auctions));
                            }),
                    error -> javafx.application.Platform.runLater(
                            () -> messageLabel.setText(error)));
        } catch (IOException | NumberFormatException exception) {
            messageLabel.setText("Không thể tải dữ liệu: " + exception.getMessage());
        }
    }

    private void showAuctions(List<AuctionViewData> auctions) {
        auctionTable.setItems(FXCollections.observableArrayList(auctions));
        if (openAuctionsCountLabel != null) {
            openAuctionsCountLabel.setText(String.valueOf(auctions.size()));
        }
        messageLabel.setText(auctions.isEmpty()
                ? "Máy chủ chưa có phiên đấu giá đang hoạt động."
                : "Đang hiển thị " + auctions.size() + " phiên từ máy chủ.");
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
    @FXML
    private void handleOpenSellerProducts(ActionEvent event) throws IOException {
        ViewNavigator.open("seller-product-view.fxml", (Node) event.getSource());
    }
}
