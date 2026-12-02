package com.auction.app.client.controller;

import com.auction.app.client.demoModel.AuctionViewData;
import com.auction.app.client.network.ClientSession;
import com.auction.app.client.view.ViewNavigator;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.util.Duration;

/** Controller for one auction room. */
public class AuctionRoomController {
    @FXML private Label productLabel;
    @FXML private Label productTypeLabel;
    @FXML private Label auctionIdLabel;
    @FXML private Label sellerLabel;
    @FXML private Label startingPriceLabel;
    @FXML private Label productDetailLabel;
    @FXML private Label endLabel;
    @FXML private Label statusLabel;
    @FXML private Label priceLabel;
    @FXML private Label messageLabel;
    @FXML private TextField amountField;
    @FXML private Button bidButton;

    @FXML private TableView<BidEntry> bidHistoryTable;
    @FXML private TableColumn<BidEntry, String> timeColumn;
    @FXML private TableColumn<BidEntry, String> bidderColumn;
    @FXML private TableColumn<BidEntry, String> amountColumn;

    private final ObservableList<BidEntry> bidHistoryList = FXCollections.observableArrayList();
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private AuctionViewData auction;
    private double latestPrice = Double.NEGATIVE_INFINITY;
    private Timeline deadlineTimer;
    private boolean active;

    @FXML
    private void initialize() {
        if (bidHistoryTable != null) {
            timeColumn.setCellValueFactory(new PropertyValueFactory<>("time"));
            bidderColumn.setCellValueFactory(new PropertyValueFactory<>("bidderId"));
            amountColumn.setCellValueFactory(new PropertyValueFactory<>("amount"));
            bidHistoryTable.setItems(bidHistoryList);
        }
    }

    public void openAuction(AuctionViewData selectedAuction, double currentPrice) {
        auction = selectedAuction;
        active = true;
        productLabel.setText(auction.getProductName());
        auctionIdLabel.setText("Mã phiên: " + auction.getAuctionId());
        endLabel.setText("Kết thúc: " + auction.getEndTime());
        priceLabel.setText(auction.getCurrentPrice());
        if (sellerLabel != null) {
            sellerLabel.setText("Người bán: " + auction.getSeller());
        }
        if (startingPriceLabel != null) {
            startingPriceLabel.setText("Giá khởi điểm: " + auction.getStartingPrice());
        }
        latestPrice = currentPrice;
        statusLabel.setText(auction.getStatus());

        bidHistoryList.clear();
        if (currentPrice > 0 && auction.getStartingPrice() != null) {
            bidHistoryList.add(new BidEntry("--:--:--", "Khởi điểm", auction.getCurrentPrice()));
        }

        try {
            ClientSession.getInstance().requestAuctionDetail(
                    auction.getAuctionId(),
                    detail -> Platform.runLater(() -> applyAuctionDetail(detail)),
                    error -> { }
            );
        } catch (IOException ignored) {
        }
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        bidButton.setDisable(!"ĐANG DIỄN RA".equals(auction.getStatus()) || !bidder);
        if (!bidder) {
            messageLabel.setText("Chỉ tài khoản người mua mới có thể đặt giá.");
        }
        ClientSession.getInstance().setBidConsumer(
                bid -> Platform.runLater(() -> handleBid(bid)));
        ClientSession.getInstance().setAuctionEndConsumer(result -> Platform.runLater(() -> {
            if (active && auction.getAuctionId().equals(result.auctionId())) {
                bidButton.setDisable(true);
                statusLabel.setText("Đã kết thúc");
                messageLabel.setText(result.winnerBidderId() == null
                        ? "Phiên đấu giá kết thúc, không có người đặt giá."
                        : "Người thắng: " + result.winnerBidderId());
                deadlineTimer.stop();
            }
        }));
        deadlineTimer = new Timeline(new KeyFrame(Duration.seconds(1), event -> checkDeadline()));
        deadlineTimer.setCycleCount(Timeline.INDEFINITE);
        deadlineTimer.play();
        checkDeadline();
    }

    private void handleBid(BidDTO bid) {
        if (!active || !auction.getAuctionId().equals(bid.auctionId())) {
            return;
        }
        if (bid.amount() > latestPrice) {
            latestPrice = bid.amount();
            String formatted = String.format(Locale.forLanguageTag("vi-VN"),
                    "%,.0f đ", latestPrice);
            priceLabel.setText(formatted);
            String timeStr = TIME_FORMATTER.format(
                    bid.bidTime() != null ? bid.bidTime() : Instant.now());
            bidHistoryList.add(0, new BidEntry(timeStr, bid.bidderId(), formatted));
        }
    }

    private void applyAuctionDetail(AuctionDetailDTO detail) {
        if (!active || detail == null) {
            return;
        }
        if (sellerLabel != null && detail.sellerUsername() != null && !detail.sellerUsername().isBlank()) {
            sellerLabel.setText("Người bán: " + detail.sellerUsername());
        }
        if (detail.product() != null) {
            ProductDetailDTO prod = detail.product();
            if (productTypeLabel != null && prod.type() != null) {
                String typeName = switch (prod.type().toUpperCase(Locale.ROOT)) {
                    case "ART" -> "🎨 TRANH NGHỆ THUẬT";
                    case "ARTIFACT" -> "🏺 CỔ VẬT";
                    case "VEHICLE" -> "🚗 PHƯƠNG TIỆN";
                    default -> prod.type();
                };
                productTypeLabel.setText(typeName);
            }
            if (productDetailLabel != null) {
                if (prod.artist() != null && !prod.artist().isBlank()) {
                    productDetailLabel.setText("Họa sĩ: " + prod.artist());
                } else if (prod.origin() != null && !prod.origin().isBlank()) {
                    productDetailLabel.setText("Xuất xứ: " + prod.origin());
                } else if (prod.manufacturingYear() != null) {
                    productDetailLabel.setText("Năm SX: " + prod.manufacturingYear());
                }
            }
        }
        bidHistoryList.clear();
        if (detail.bids() != null) {
            for (BidDTO bid : detail.bids()) {
                String timeStr = TIME_FORMATTER.format(
                        bid.bidTime() != null ? bid.bidTime() : Instant.now());
                String amountStr = String.format(Locale.forLanguageTag("vi-VN"),
                        "%,.0f đ", bid.amount());
                bidHistoryList.add(0, new BidEntry(timeStr, bid.bidderId(), amountStr));
            }
        }
        double startPrice = detail.product() != null
                ? detail.product().startingPrice()
                : 0;
        String startPriceStr = startPrice > 0
                ? String.format(Locale.forLanguageTag("vi-VN"), "%,.0f đ", startPrice)
                : auction.getStartingPrice();
        if (startPriceStr != null) {
            bidHistoryList.add(new BidEntry("--:--:--", "Khởi điểm", startPriceStr));
        }
    }

    private void checkDeadline() {
        if (auction != null && !Instant.now().isBefore(auction.getEndsAt())) {
            bidButton.setDisable(true);
            statusLabel.setText("Đã đến thời điểm kết thúc");
            messageLabel.setText("Đang chờ máy chủ xác nhận kết quả.");
            deadlineTimer.stop();
        }
    }

    @FXML
    private void placeBid() {
        String bidderId = ClientSession.getInstance().getCurrentUserId();
        if (bidderId == null || bidderId.isBlank()) {
            messageLabel.setText("Vui lòng đăng nhập để đặt giá.");
            return;
        }
        if (!"BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole())) {
            messageLabel.setText("Chỉ tài khoản người mua mới có thể đặt giá.");
            return;
        }
        final double amount;
        try {
            amount = Double.parseDouble(amountField.getText().trim());
        } catch (NumberFormatException exception) {
            messageLabel.setText("Vui lòng nhập giá hợp lệ.");
            return;
        }
        if (!Double.isFinite(amount) || amount <= 0) {
            messageLabel.setText("Giá đặt phải là số hữu hạn lớn hơn 0.");
            return;
        }
        if (!Instant.now().isBefore(auction.getEndsAt())) {
            checkDeadline();
            return;
        }
        messageLabel.setText("Đang gửi giá...");
        CompletableFuture.runAsync(() -> {
            try {
                ClientSession.getInstance().placeBid(auction.getAuctionId(), bidderId, amount,
                        error -> Platform.runLater(() -> {
                            if (active) {
                                messageLabel.setText(error);
                            }
                        }));
            } catch (IOException | NumberFormatException exception) {
                Platform.runLater(() -> {
                    if (active) {
                        messageLabel.setText("Không thể gửi giá: " + exception.getMessage());
                    }
                });
            }
        });
    }

    @FXML
    private void backToList(ActionEvent event) throws IOException {
        active = false;
        deadlineTimer.stop();
        ClientSession.getInstance().setBidConsumer(null);
        ClientSession.getInstance().setAuctionEndConsumer(null);
        ViewNavigator.open("main-page.fxml", (Node) event.getSource());
    }

    /**
     * Bản ghi đại diện cho một lượt đặt giá trong bảng lịch sử.
     */
    public static class BidEntry {
        private final String time;
        private final String bidderId;
        private final String amount;

        public BidEntry(String time, String bidderId, String amount) {
            this.time = time;
            this.bidderId = bidderId;
            this.amount = amount;
        }

        public String getTime() {
            return time;
        }

        public String getBidderId() {
            return bidderId;
        }

        public String getAmount() {
            return amount;
        }
    }
}
