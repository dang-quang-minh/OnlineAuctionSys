package com.auction.app.client.controller;

import com.auction.app.client.view.ViewNavigator;
import com.auction.app.client.network.AuctionGateway;
import com.auction.app.common.dto.AuctionDTO;
import com.auction.app.common.dto.LoginResultDTO;
import com.auction.app.common.model.AuctionStatus;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.event.ActionEvent;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionException;

public class LoginController {
    @javafx.fxml.FXML
    private TextField usernameField;
    @javafx.fxml.FXML
    private PasswordField passwordField;
    @javafx.fxml.FXML
    private TextField visiblePasswordField;
    @javafx.fxml.FXML
    private CheckBox showPasswordCheckBox;
    @javafx.fxml.FXML
    private Label errorLabel;
    @javafx.fxml.FXML
    private VBox liveAuctionsList;
    private final Map<Label, AuctionDTO> countdownLabels = new LinkedHashMap<>();
    private Timeline auctionCountdown;

    @javafx.fxml.FXML
    private void initialize() {
        auctionCountdown = new Timeline(
                new KeyFrame(Duration.seconds(1), event -> updateAuctionCountdowns()));
        auctionCountdown.setCycleCount(Animation.INDEFINITE);
        liveAuctionsList.sceneProperty().addListener((observable, previousScene, currentScene) -> {
            if (currentScene == null) {
                auctionCountdown.stop();
            } else {
                auctionCountdown.playFromStart();
            }
        });
        if (liveAuctionsList.getScene() != null) {
            auctionCountdown.playFromStart();
        }
        loadLiveAuctions();
    }

    // Tải danh sách các phiên đấu giá đang diễn ra từ máy chủ và hiển thị lên giao diện.
    private void loadLiveAuctions() {
        AuctionGateway.getInstance().requestAuctions()
                .whenComplete((auctions, error) ->
                        javafx.application.Platform.runLater(() -> {
                            if (error != null) {
                                addAuctionMessage("Không thể tải phiên đấu giá từ máy chủ.");
                                return;
                            }
                            showLiveAuctions(auctions);
                        }));
    }

    // Hiển thị tối đa 3 thẻ (card) phiên đấu giá đang mở hoặc đang diễn ra lên khu vực nổi bật.
    private void showLiveAuctions(List<AuctionDTO> auctions) {
        liveAuctionsList.getChildren().clear();
        countdownLabels.clear();
        if (auctions == null || auctions.isEmpty()) {
            addAuctionMessage("Hiện chưa có phiên đấu giá nào.");
            return;
        }

        auctions.stream()
                .filter(auction -> auction.status() == AuctionStatus.OPEN
                        || auction.status() == AuctionStatus.RUNNING)
                .limit(3)
                .forEach(auction -> liveAuctionsList.getChildren().add(buildAuctionTicket(auction)));

        if (liveAuctionsList.getChildren().isEmpty()) {
            addAuctionMessage("Hiện chưa có phiên đấu giá nào.");
        }
    }

    // Xóa danh sách phiên đang hiển thị
    // và thay thế bằng một dòng thông báo trạng thái (ví dụ: đang tải, danh sách trống hoặc lỗi kết nối).
    private void addAuctionMessage(String message) {
        // Dọn sạch các thẻ phiên đấu giá cũ và danh sách nhãn đếm ngược hiện tại.
        liveAuctionsList.getChildren().clear();
        countdownLabels.clear();

        // Tạo nhãn thông báo mới, gắn style chữ mờ (text-muted)
        // và bật tự động xuống dòng (wrapText) để không bị tràn khung.
        Label item = new Label(message);
        item.getStyleClass().addAll("text-muted", "login-auction-message");
        item.setWrapText(true);

        // Đưa nhãn thông báo vào khu vực hiển thị.
        liveAuctionsList.getChildren().add(item);
    }

    // Dựng thẻ giao diện (ticket/card) hiển thị tóm tắt một phiên đấu giá
    // gồm: biểu tượng, tên sản phẩm, trạng thái, giá hiện tại và đồng hồ đếm ngược.
    private HBox buildAuctionTicket(AuctionDTO auction) {
        HBox ticket = new HBox(10);
        ticket.setAlignment(Pos.CENTER_LEFT);
        ticket.getStyleClass().add("login-auction-ticket");

        StackPane productIcon = new StackPane();
        productIcon.getStyleClass().add("login-ticket-icon");
        Label giftIcon = new Label("🎁");
        giftIcon.getStyleClass().add("login-ticket-glyph");
        productIcon.getChildren().add(giftIcon);

        VBox productDetails = new VBox(2);
        productDetails.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(productDetails, Priority.ALWAYS);
        Label productName = new Label(auction.productName() == null
                || auction.productName().isBlank() ? "Sản phẩm đấu giá" : auction.productName());
        productName.getStyleClass().add("login-ticket-name");
        productName.setWrapText(true);
        Label auctionStatus = new Label(auction.status() == AuctionStatus.RUNNING
                ? "ĐANG DIỄN RA" : "SẮP MỞ");
        auctionStatus.getStyleClass().add("login-ticket-status");
        HBox productHeading = new HBox(6, productName, auctionStatus);
        productHeading.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(productName, Priority.ALWAYS);
        String price = String.format(Locale.forLanguageTag("vi-VN"),
                "%,.0f đ", auction.currentPrice());
        Label currentPrice = new Label(price);
        currentPrice.getStyleClass().add("login-ticket-price");
        productDetails.getChildren().addAll(productHeading, currentPrice);

        VBox countdown = new VBox(2);
        countdown.setAlignment(Pos.CENTER);
        countdown.getStyleClass().add("login-ticket-countdown");
        Label fireIcon = new Label("🔥");
        fireIcon.getStyleClass().add("login-ticket-fire");
        long secondsRemaining = auction.endsAt() == null
                ? 0 : Math.max(0, auction.endsAt().getEpochSecond()
                        - Instant.now().getEpochSecond());
        Label remainingTime = new Label(formatRemainingTime(secondsRemaining));
        remainingTime.getStyleClass().add("login-ticket-time");
        countdownLabels.put(remainingTime, auction);
        countdown.getChildren().addAll(fireIcon, remainingTime);

        ticket.getChildren().addAll(productIcon, productDetails, countdown);
        return ticket;
    }

    // Cập nhật đồng hồ đếm ngược thời gian còn lại trên tất cả các thẻ phiên đấu giá đang hiển thị.
    private void updateAuctionCountdowns() {
        countdownLabels.forEach((label, auction) -> {
            long secondsRemaining = auction.endsAt() == null
                    ? 0 : Math.max(0, auction.endsAt().getEpochSecond()
                            - Instant.now().getEpochSecond());
            label.setText(formatRemainingTime(secondsRemaining));
        });
    }

    private String formatRemainingTime(long seconds) {
        if (seconds <= 0) {
            return "Đã kết thúc";
        }
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainingSeconds = seconds % 60;
        if (hours > 0) {
            return String.format("%dh %02dm", hours, minutes);
        }
        if (minutes > 0) {
            return String.format("%dm %02ds", minutes, remainingSeconds);
        }
        return remainingSeconds + " giây";
    }

    // Xử lý sự kiện khi người dùng nhấn nút Đăng nhập:
    // kiểm tra dữ liệu đầu vào và gửi yêu cầu xác thực bất đồng bộ tới máy chủ.
    @javafx.fxml.FXML
    private void handleLogin(ActionEvent event) {
        String username = usernameField.getText().trim();
        String password = showPasswordCheckBox.isSelected()
                ? visiblePasswordField.getText() : passwordField.getText();
        if (username.isBlank() || password.isBlank()) {
            errorLabel.setText("Vui lòng nhập tên đăng nhập và mật khẩu.");
            return;
        }
        Node source = (Node) event.getSource();
        errorLabel.setText("Đang kết nối máy chủ...");
        AuctionGateway.getInstance().login(username, password)
                .whenComplete((result, error) ->
                        javafx.application.Platform.runLater(() -> {
                            if (error != null) {
                                errorLabel.setText("Không thể kết nối máy chủ: "
                                        + errorMessage(error));
                            } else {
                                handleLoginResult(result, source);
                            }
                        }));
    }

    // Xử lý kết quả phản hồi đăng nhập từ Server
    // và điều hướng sang màn hình chức năng tương ứng với vai trò (Role) của người dùng.
    private void handleLoginResult(LoginResultDTO result, Node source) {
        javafx.application.Platform.runLater(() -> {
            if (!result.success()) {
                errorLabel.setText(result.message());
                return;
            }
            errorLabel.setText("");
            try {
                String targetView = resolveViewByRole(result.role());
                ViewNavigator.open(targetView, source);
            } catch (IOException exception) {
                errorLabel.setText("Không thể mở màn hình: " + exception.getMessage());
            }
        });
    }

    // Xác định tệp giao diện FXML đích cần mở
    // dựa trên vai trò (Role) của tài khoản sau khi đăng nhập thành công.
    private String resolveViewByRole(String role) {
        if ("SELLER".equalsIgnoreCase(role)) {
            return "main-page.fxml";
        }
        if ("ADMIN".equalsIgnoreCase(role)) {
            return "main-page.fxml";
        }
        return "main-page.fxml";
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null
                ? error.getCause() : error;
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    // Bật/tắt chế độ hiển thị mật khẩu rõ khi người dùng tích hoặc bỏ tích ô "Hiện mật khẩu".
    @javafx.fxml.FXML
    private void togglePasswordVisibility() {
        boolean visible = showPasswordCheckBox.isSelected();
        if (visible) {
            visiblePasswordField.setText(passwordField.getText());
        } else {
            passwordField.setText(visiblePasswordField.getText());
        }
        passwordField.setVisible(!visible);
        passwordField.setManaged(!visible);
        visiblePasswordField.setVisible(visible);
        visiblePasswordField.setManaged(visible);
    }

    @javafx.fxml.FXML
    private void openSignup(ActionEvent event) throws IOException {
        ViewNavigator.open("signup-view.fxml", (Node) event.getSource());
    }

    @javafx.fxml.FXML
    private void handleToggleTheme(ActionEvent event) {
        com.auction.app.client.view.ThemeManager.toggleTheme(((Node) event.getSource()).getScene());
    }
}
