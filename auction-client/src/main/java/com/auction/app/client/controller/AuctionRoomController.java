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
import java.util.Objects;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.layout.Border;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.ClosePath;
import javafx.scene.shape.HLineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.QuadCurveTo;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.VLineTo;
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
    @FXML private Label countdownLabel;
    @FXML private Label liveIndicator;
    @FXML private Label resultLabel;
    @FXML private TextField incrementField;
    @FXML private VBox bidEntryCard;
    @FXML private VBox resultPanel;
    @FXML private HBox bidIncrementControls;
    @FXML private TextField amountField;
    @FXML private Button bidButton;

    @FXML private TableView<BidEntry> bidHistoryTable;
    @FXML private TableColumn<BidEntry, String> timeColumn;
    @FXML private TableColumn<BidEntry, String> bidderColumn;
    @FXML private TableColumn<BidEntry, String> amountColumn;
    @FXML private LineChart<Number, Number> priceChart;
    @FXML private NumberAxis bidIndexAxis;
    @FXML private NumberAxis priceAxis;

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
    private double currentPrice;
    private final XYChart.Series<Number, Number> priceSeries = new XYChart.Series<>();

    @FXML
    private void initialize() {
        configurePriceChart();
        if (bidHistoryTable != null) {
            // Căn giữa nội dung cho cả 3 cột: Thời gian, Người đặt và Mức giá.
            timeColumn.setStyle("-fx-alignment: CENTER;");
            bidderColumn.setStyle("-fx-alignment: CENTER;");
            amountColumn.setStyle("-fx-alignment: CENTER;");

            // Tạo khung bo góc (clip) gắn động theo kích thước bảng để các góc bảng không bị tràn viền vuông.
            Rectangle tableClip = new Rectangle();
            tableClip.widthProperty().bind(bidHistoryTable.widthProperty());
            tableClip.heightProperty().bind(bidHistoryTable.heightProperty());
            tableClip.setArcWidth(28);
            tableClip.setArcHeight(28);
            bidHistoryTable.setClip(tableClip);

            // Bo góc đồng bộ cho phần tiêu đề (header) ngay khi TableView khởi tạo xong giao diện (Skin).
            bidHistoryTable.skinProperty().addListener((observable, oldSkin, newSkin) ->
                    Platform.runLater(this::clipBidHistoryHeader));
            Platform.runLater(this::clipBidHistoryHeader);

            // Ánh xạ dữ liệu từ các thuộc tính của đối tượng Bid vào từng cột tương ứng.
            timeColumn.setCellValueFactory(new PropertyValueFactory<>("time"));
            bidderColumn.setCellValueFactory(new PropertyValueFactory<>("bidderId"));
            amountColumn.setCellValueFactory(new PropertyValueFactory<>("amount"));

            // Tùy chỉnh ô dữ liệu không viền (borderless) cho cột Thời gian và Người đặt.
            timeColumn.setCellFactory(column -> borderlessBidCell());
            bidderColumn.setCellFactory(column -> borderlessBidCell());

            // Tùy chỉnh cột Mức giá: làm nổi bật chữ cho mức giá dẫn đầu (cao nhất).
            amountColumn.setCellFactory(column -> new TableCell<>() {
                {
                    setAlignment(Pos.CENTER);
                    setBorder(Border.EMPTY);
                }

                @Override
                protected void updateItem(String amount, boolean empty) {
                    super.updateItem(amount, empty);
                    setText(empty ? null : amount);
                    int rowIndex = getIndex();
                    BidEntry entry = empty || rowIndex < 0 || rowIndex >= bidHistoryList.size()
                            ? null : bidHistoryList.get(rowIndex);
                    // Xóa class cũ trước khi kiểm tra để tránh lỗi dính style khi TableView tái sử dụng ô.
                    getStyleClass().remove("leading-bid-amount");
                    if (entry != null && entry.isLeading()) {
                        getStyleClass().add("leading-bid-amount");
                    }
                }
            });
            // Tùy chỉnh cả hàng (Row): tô màu nền nổi bật cho lượt đặt giá đang dẫn đầu.
            bidHistoryTable.setRowFactory(table -> new TableRow<>() {
                @Override
                protected void updateItem(BidEntry entry, boolean empty) {
                    super.updateItem(entry, empty);
                    getStyleClass().remove("leading-bid-row");
                    if (!empty && entry != null && entry.isLeading()) {
                        getStyleClass().add("leading-bid-row");
                    }
                }
            });
            // Gắn danh sách ObservableList vào bảng để giao diện tự động cập nhật khi có lượt đặt giá mới.
            bidHistoryTable.setItems(bidHistoryList);
        }
    }

    private static <T> TableCell<BidEntry, T> borderlessBidCell() {
        return new TableCell<>() {
            {
                setAlignment(Pos.CENTER);
                setBorder(Border.EMPTY);
            }

            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.toString());
            }
        };
    }

    private void clipBidHistoryHeader() {
        Node header = bidHistoryTable.lookup(".column-header-background");
        if (header == null) {
            return;
        }

        double radius = 18;
        HLineTo topEdge = new HLineTo();
        topEdge.xProperty().bind(header.layoutBoundsProperty().map(bounds ->
                Math.max(radius, bounds.getWidth() - radius)));

        QuadCurveTo topRight = new QuadCurveTo();
        topRight.controlXProperty().bind(header.layoutBoundsProperty().map(bounds -> bounds.getWidth()));
        topRight.setControlY(0);
        topRight.xProperty().bind(header.layoutBoundsProperty().map(bounds -> bounds.getWidth()));
        topRight.setY(radius);

        VLineTo rightEdge = new VLineTo();
        rightEdge.yProperty().bind(header.layoutBoundsProperty().map(bounds -> bounds.getHeight()));

        VLineTo leftEdge = new VLineTo(radius);
        QuadCurveTo topLeft = new QuadCurveTo(0, 0, radius, 0);
        Path headerClip = new Path(
                new MoveTo(radius, 0),
                topEdge,
                topRight,
                rightEdge,
                new HLineTo(0),
                leftEdge,
                topLeft,
                new ClosePath());
        header.setClip(headerClip);
    }

    public void openAuction(AuctionViewData selectedAuction, double currentPrice) {
        auction = selectedAuction;
        active = true;
        ended = isTerminalStatus(auction.getStatus());
        running = "ĐANG DIỄN RA".equalsIgnoreCase(auction.getStatus());
        bidPending = false;
        this.currentPrice = Double.isFinite(currentPrice)
                ? currentPrice : parsePrice(auction.getCurrentPrice());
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
        roomBids = new AuctionRoomBids(Double.isFinite(this.currentPrice) ? this.currentPrice : 0);
        statusLabel.setText(auction.getStatus());

        startingPrice = auction.getStartingPrice();
        refreshBidHistory();
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        updateSessionControls();
        if (ended) {
            showResult(auction.getWinnerDisplay(), currentPrice);
        }
        updateBidButton();
        if (!bidder) {
            messageLabel.setText("Chỉ tài khoản người mua mới có thể đặt giá.");
        }
        ClientSession.getInstance().setBidConsumer(
                bid -> Platform.runLater(() -> handleBid(bid)));
        // Lắng nghe broadcast REFRESH để cập nhật ngay hạn chót Anti-sniping (+30s) hoặc trạng thái hủy phiên.
        ClientSession.getInstance().setAuctionRefreshConsumer(
                () -> Platform.runLater(this::requestLatestAuctionDetail));
        ClientSession.getInstance().setAuctionEndConsumer(result -> Platform.runLater(() -> {
            if (active && auction.getAuctionId().equals(result.auctionId())) {
                bidButton.setDisable(true);
                ended = true;
                running = false;
                statusLabel.setText("Đã kết thúc");
                updatePrice(result.finalPrice());
                showResult(result.displayWinner(), result.finalPrice());
                updateSessionControls();
                updateBidButton();
                if (deadlineTimer != null) {
                    deadlineTimer.stop();
                }
            }
        }));
        deadlineTimer = new Timeline(new KeyFrame(Duration.seconds(1), event -> checkDeadline()));
        deadlineTimer.setCycleCount(Timeline.INDEFINITE);
        deadlineTimer.play();
        checkDeadline();
        requestLatestAuctionDetail();
    }

    // Tải lại chi tiết phiên mới nhất từ server (lúc mới vào phòng hoặc khi nhận broadcast REFRESH).
    private void requestLatestAuctionDetail() {
        if (!active || auction == null) {
            return;
        }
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
        // Đồng bộ lại thời gian kết thúc (endsAt) từ server để cập nhật đồng hồ nếu anti-sniping gia hạn thêm 30s
        AuctionGateway.getInstance().requestAuctionDetail(auction.getAuctionId())
                .whenComplete((detail, error) -> Platform.runLater(() -> {
                    if (active && error == null) {
                        applyAuctionDetail(detail);
                    }
                }));
    }

    private void applyAuctionDetail(AuctionDetailDTO detail) {
        if (!active || detail == null || detail.auction() == null
                || !auction.getAuctionId().equals(detail.auction().auctionId())) {
            return;
        }
        Instant previousEndsAt = auction.getEndsAt();
        Instant latestEndsAt = detail.auction().endsAt();
        String latestStatus = AuctionDtoMapper.toViewData(detail.auction()).getStatus();
        boolean deadlineExtended = previousEndsAt != null && latestEndsAt != null
                && latestEndsAt.isAfter(previousEndsAt);
        boolean endsAtChanged = latestEndsAt != null && !latestEndsAt.equals(previousEndsAt);
        boolean statusChanged = latestStatus != null && !latestStatus.equals(auction.getStatus());
        boolean winnerChanged = !Objects.equals(detail.auction().winnerUsername(), auction.getWinnerUsername());
        if (endsAtChanged || statusChanged || winnerChanged) {
            auction = new AuctionViewData(
                    auction.getAuctionId(),
                    auction.getProductName(),
                    auction.getSeller(),
                    auction.getStartingPrice(),
                    formatPrice(detail.auction().currentPrice()),
                    detail.auction().bidCount(),
                    latestEndsAt != null ? latestEndsAt : previousEndsAt,
                    latestStatus,
                    auction.getDescription(),
                    detail.auction().winnerBidderId(),
                    detail.auction().winnerUsername());
            endLabel.setText("Kết thúc: " + auction.getEndTime());
        }
        updatePrice(detail.auction().currentPrice());
        if (!ended) {
            running = detail.auction().status() == AuctionStatus.RUNNING;
            statusLabel.setText(latestStatus);
            ended = isTerminalStatus(detail.auction().status().name());
            if (ended) {
                running = false;
                showResult(detail.auction().displayWinner(), detail.auction().currentPrice());
                if (deadlineTimer != null) {
                    deadlineTimer.stop();
                }
            } else if (deadlineExtended) {
                // Anti-sniping vừa gia hạn thêm 30 giây: bật lại bộ đếm nếu đã dừng và thông báo trên UI.
                if (deadlineTimer != null) {
                    deadlineTimer.play();
                }
                messageLabel.setText("Phiên đấu giá đã được gia hạn thêm 30 giây (Anti-sniping).");
            }
            updateSessionControls();
            updateBidButton();
        } else {
            showResult(detail.auction().displayWinner(), detail.auction().currentPrice());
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
        boolean priceIncreased = roomBids.updatePrice(price);
        if (Double.isFinite(price) && price >= 0
                && (!Double.isFinite(currentPrice) || priceIncreased)) {
            currentPrice = price;
            priceLabel.setText(formatPrice(price));
        }
    }

    private static String formatPrice(double amount) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,.0f đ", amount);
    }

    private static double parsePrice(String amount) {
        if (amount == null) {
            return Double.NaN;
        }
        String digits = amount.replaceAll("[^0-9]", "");
        if (digits.isBlank()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(digits);
        } catch (NumberFormatException exception) {
            return Double.NaN;
        }
    }

    private void refreshBidHistory() {
        bidHistoryList.clear();
        var sortedBids = roomBids.inDescendingPriceOrder();
        for (int index = 0; index < sortedBids.size(); index++) {
            var bid = sortedBids.get(index);
            bidHistoryList.add(new BidEntry(
                        bid.bidTime() == null ? "--:--:--" : TIME_FORMATTER.format(bid.bidTime()),
                        bid.displayBidder(), formatPrice(bid.amount()), index == 0));
        }
        if (startingPrice != null && !startingPrice.isBlank() && !"—".equals(startingPrice)) {
            bidHistoryList.add(new BidEntry("--:--:--", "Khởi điểm", startingPrice, false));
        }
        refreshPriceChart();
    }

    private void configurePriceChart() {
        if (priceChart == null) {
            return;
        }
        priceChart.setAnimated(false);
        priceChart.setLegendVisible(false);
        priceChart.setCreateSymbols(true);
        priceChart.setAlternativeColumnFillVisible(false);
        priceChart.setAlternativeRowFillVisible(false);
        bidIndexAxis.setLabel("Lượt đặt giá");
        bidIndexAxis.setForceZeroInRange(true);
        priceAxis.setLabel("Giá (đ)");
        priceChart.getData().setAll(priceSeries);
    }

    private void refreshPriceChart() {
        if (priceChart == null || roomBids == null) {
            return;
        }
        priceSeries.getData().clear();
        double openingPrice = parsePrice(startingPrice);
        int bidIndex = Double.isFinite(openingPrice) ? 0 : -1;
        if (Double.isFinite(openingPrice)) {
            priceSeries.getData().add(chartPoint(0, openingPrice, "Giá khởi điểm"));
        }
        for (BidDTO bid : roomBids.inChronologicalOrder()) {
            priceSeries.getData().add(chartPoint(++bidIndex, bid.amount(), bid.bidTime()));
        }
    }

    private XYChart.Data<Number, Number> chartPoint(int bidIndex, double amount, Instant bidTime) {
        String label = bidTime == null ? "Thời gian không xác định" : TIME_FORMATTER.format(bidTime);
        return chartPoint(bidIndex, amount, label);
    }

    private XYChart.Data<Number, Number> chartPoint(int bidIndex, double amount, String label) {
        XYChart.Data<Number, Number> point = new XYChart.Data<>(bidIndex, amount);
        point.nodeProperty().addListener((observable, oldNode, node) -> {
            if (node != null) {
                Tooltip.install(node, new Tooltip(label + "\n" + formatPrice(amount)));
            }
        });
        return point;
    }

    private void updateBidButton() {
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        boolean deadlinePassed = auction != null && !Instant.now().isBefore(auction.getEndsAt());
        bidButton.setText(ended || deadlinePassed ? "Phiên đã kết thúc" : "ĐẶT GIÁ NGAY");
        bidButton.setDisable(!active || !running || ended || bidPending || !bidder || deadlinePassed
                || !Double.isFinite(currentPrice));
    }

    private void updateSessionControls() {
        boolean bidder = "BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole());
        boolean beforeDeadline = auction != null && Instant.now().isBefore(auction.getEndsAt());
        boolean isLive = running && !ended && beforeDeadline;
        boolean canBid = isLive && bidder && Double.isFinite(currentPrice);
        bidEntryCard.setVisible(canBid);
        bidEntryCard.setManaged(canBid);
        amountField.setDisable(!canBid);
        incrementField.setDisable(!canBid);
        liveIndicator.setText(isLive ? "● Live" : ended ? "● Kết thúc" : "● Chưa bắt đầu");
        liveIndicator.getStyleClass().remove("live-indicator-ended");
        if (!isLive) {
            liveIndicator.getStyleClass().add("live-indicator-ended");
        }
        countdownLabel.setVisible(!ended);
        countdownLabel.setManaged(!ended);
        if (ended) {
            countdownLabel.setText("ĐÃ KẾT THÚC");
        } else if (isLive) {
            updateCountdown();
        } else {
            countdownLabel.setText(beforeDeadline ? "CHƯA BẮT ĐẦU" : "ĐANG XÁC NHẬN KẾT QUẢ");
            if (running && !ended && !Double.isFinite(currentPrice)) {
                messageLabel.setText("Đang tải mức giá hiện tại từ máy chủ.");
            }
        }
        resultPanel.setVisible(ended);
        resultPanel.setManaged(ended);
    }

    private void updateCountdown() {
        if (auction == null || countdownLabel == null) {
            return;
        }
        long seconds = Math.max(0, java.time.Duration.between(Instant.now(), auction.getEndsAt()).getSeconds());
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainingSeconds = seconds % 60;
        countdownLabel.setText(String.format(Locale.ROOT, "%02d : %02d : %02d", hours, minutes, remainingSeconds));
    }

    private void showResult(String winner, double finalPrice) {
        if (winner == null || winner.isBlank()) {
            resultLabel.setText(isCanceled()
                    ? "Phiên đấu giá đã bị hủy."
                    : "Không có người đặt giá hợp lệ trong phiên này.");
        } else {
            resultLabel.setText("Người chiến thắng: " + winner + " · Giá cuối: " + formatPrice(finalPrice));
        }
        resultPanel.setVisible(true);
        resultPanel.setManaged(true);
    }

    private boolean isCanceled() {
        return auction != null && ("CANCELED".equalsIgnoreCase(auction.getStatus())
                || "ĐÃ HỦY".equalsIgnoreCase(auction.getStatus()));
    }

    private static boolean isTerminalStatus(String status) {
        if (status == null) {
            return false;
        }
        String normalized = status.toUpperCase(Locale.ROOT);
        return normalized.equals("FINISHED") || normalized.equals("PAID") || normalized.equals("CANCELED")
                || normalized.equals("ĐÃ KẾT THÚC") || normalized.equals("ĐÃ THANH TOÁN")
                || normalized.equals("ĐÃ HỦY");
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() == null ? "Lỗi kết nối." : cause.getMessage();
    }

    private void checkDeadline() {
        updateBidButton();
        if (running && !ended && Instant.now().isBefore(auction.getEndsAt())) {
            updateCountdown();
            return;
        }
        if (!ended && auction != null && !Instant.now().isBefore(auction.getEndsAt())) {
            statusLabel.setText("Đã đến thời điểm kết thúc");
            messageLabel.setText("Đang chờ máy chủ xác nhận kết quả.");
            resultLabel.setText("Máy chủ đang xác nhận người chiến thắng và mức giá cuối cùng.");
            resultPanel.setVisible(true);
            resultPanel.setManaged(true);
            liveIndicator.setText("● Kết thúc");
            liveIndicator.getStyleClass().remove("live-indicator-ended");
            liveIndicator.getStyleClass().add("live-indicator-ended");
            updateSessionControls();
            deadlineTimer.stop();
        }
    }

    @FXML
    private void applyBidIncrement(ActionEvent event) {
        if (!running || ended || auction == null
                || !Instant.now().isBefore(auction.getEndsAt())
                || !"BIDDER".equalsIgnoreCase(ClientSession.getInstance().getCurrentUserRole())) {
            return;
        }
        final double increment;
        try {
            increment = Double.parseDouble(incrementField.getText().trim().replace(".", ""));
        } catch (NumberFormatException exception) {
            messageLabel.setText("Vui lòng nhập số tiền muốn tăng hợp lệ.");
            return;
        }
        if (!Double.isFinite(increment) || increment <= 0) {
            messageLabel.setText("Số tiền muốn tăng phải lớn hơn 0.");
            return;
        }
        amountField.setText(String.format(Locale.ROOT, "%.0f", currentPrice + increment));
        messageLabel.setText("Mức giá mới dự kiến: " + formatPrice(currentPrice + increment));
        incrementField.clear();
    }

    @FXML
    private void placeBid() {
        if (!active || ended || !running || auction == null
                || !Instant.now().isBefore(auction.getEndsAt())) {
            checkDeadline();
            return;
        }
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
            amount = Double.parseDouble(amountField.getText().trim().replace(".", ""));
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
        if (deadlineTimer != null) {
            deadlineTimer.stop();
        }
        ClientSession.getInstance().setBidConsumer(null);
        ClientSession.getInstance().setAuctionRefreshConsumer(null);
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
        private final boolean leading;

        public BidEntry(String time, String bidderId, String amount) {
            this(time, bidderId, amount, false);
        }

        public BidEntry(String time, String bidderId, String amount, boolean leading) {
            this.time = time;
            this.bidderId = bidderId;
            this.amount = amount;
            this.leading = leading;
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

        public boolean isLeading() {
            return leading;
        }
    }
}
