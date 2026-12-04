package com.auction.app.client.controller;

import com.auction.app.client.demoData.AuctionDtoMapper;
import com.auction.app.client.demoModel.AuctionViewData;
import com.auction.app.client.network.AuctionGateway;
import com.auction.app.client.network.ClientSession;
import com.auction.app.client.view.ViewNavigator;
import com.auction.app.common.dto.AuctionDetailDTO;
import com.auction.app.common.dto.BidDTO;
import com.auction.app.common.dto.ProductDetailDTO;
import com.auction.app.common.model.AuctionStatus;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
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
    private AuctionRoomBids roomBids;
    private Timeline deadlineTimer;
    private boolean active;
    private boolean running;
    private boolean ended;
    private boolean bidPending;
    private String startingPrice;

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
        ended = false;
        running = "ĐANG DIỄN RA".equals(auction.getStatus());
        bidPending = false;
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
        roomBids = new AuctionRoomBids(currentPrice);
        statusLabel.setText(auction.getStatus());

        startingPrice = auction.getStartingPrice();
        refreshBidHistory();
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        updateBidButton();
        if (!bidder) {
            messageLabel.setText("Chỉ tài khoản người mua mới có thể đặt giá.");
        }
        ClientSession.getInstance().setBidConsumer(
                bid -> Platform.runLater(() -> handleBid(bid)));
        ClientSession.getInstance().setAuctionEndConsumer(result -> Platform.runLater(() -> {
            if (active && auction.getAuctionId().equals(result.auctionId())) {
                bidButton.setDisable(true);
                ended = true;
                running = false;
                statusLabel.setText("Đã kết thúc");
                updatePrice(result.finalPrice());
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
        AuctionGateway.getInstance().requestAuctionDetail(auction.getAuctionId())
                .whenComplete((detail, error) -> Platform.runLater(() -> {
                    if (!active) {
                        return;
                    }
                    if (error != null) {
                        messageLabel.setText("Không thể tải chi tiết phiên: " + errorMessage(error));
                    } else {
                        applyAuctionDetail(detail);
                    }
                }));
    }

    private void handleBid(BidDTO bid) {
        if (!active || !auction.getAuctionId().equals(bid.auctionId())) {
            return;
        }
        updatePrice(bid.amount());
        if (roomBids.add(bid)) {
            refreshBidHistory();
        }
    }

    private void applyAuctionDetail(AuctionDetailDTO detail) {
        if (!active || detail == null || detail.auction() == null
                || !auction.getAuctionId().equals(detail.auction().auctionId())) {
            return;
        }
        updatePrice(detail.auction().currentPrice());
        if (!ended) {
            running = detail.auction().status() == AuctionStatus.RUNNING;
            statusLabel.setText(AuctionDtoMapper.toViewData(detail.auction()).getStatus());
            updateBidButton();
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
        roomBids.addAll(detail.bids());
        if (detail.product() != null) {
            startingPrice = formatPrice(detail.product().startingPrice());
            if (startingPriceLabel != null) {
                startingPriceLabel.setText("Giá khởi điểm: " + startingPrice);
            }
        }
        refreshBidHistory();
    }

    private void updatePrice(double price) {
        if (roomBids.updatePrice(price)) {
            priceLabel.setText(formatPrice(price));
        }
    }

    private static String formatPrice(double amount) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,.0f đ", amount);
    }

    private void refreshBidHistory() {
        bidHistoryList.clear();
        roomBids.inDescendingPriceOrder().stream()
                .forEach(bid -> bidHistoryList.add(new BidEntry(
                        bid.bidTime() == null ? "--:--:--" : TIME_FORMATTER.format(bid.bidTime()),
                        bid.bidderId(), formatPrice(bid.amount()))));
        if (startingPrice != null && !startingPrice.isBlank() && !"—".equals(startingPrice)) {
            bidHistoryList.add(new BidEntry("--:--:--", "Khởi điểm", startingPrice));
        }
    }

    private void updateBidButton() {
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        bidButton.setDisable(!active || !running || ended || bidPending || !bidder
                || !Instant.now().isBefore(auction.getEndsAt()));
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() == null ? "Lỗi kết nối." : cause.getMessage();
    }

    private void checkDeadline() {
        if (!ended && auction != null && !Instant.now().isBefore(auction.getEndsAt())) {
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
        bidPending = true;
        updateBidButton();
        AuctionGateway.getInstance().placeBid(auction.getAuctionId(), amount)
                .whenComplete((bid, error) -> Platform.runLater(() -> {
                    if (!active) {
                        return;
                    }
                    bidPending = false;
                    updateBidButton();
                    if (error != null) {
                        messageLabel.setText("Không thể đặt giá: " + errorMessage(error));
                    } else {
                        handleBid(bid);
                        if (!ended) {
                            messageLabel.setText("Đặt giá thành công.");
                        }
                    }
                }));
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
