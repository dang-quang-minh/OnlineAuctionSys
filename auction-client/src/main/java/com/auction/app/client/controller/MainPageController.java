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
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Separator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.time.Instant;
import java.util.Comparator;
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

    // Hàm khởi tạo giao diện màn hình chính (chạy tự động ngay sau khi nạp file FXML):
    // phân quyền nút chức năng, cấu hình tìm kiếm và định dạng bảng.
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

            // Hiển thị thông tin sản phẩm gồm 2 dòng trong một ô bảng:
            // tên sản phẩm nổi bật ở trên và mã phiên đấu giá (#ID) ở dưới.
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

            // Hiển thị nhãn trạng thái dạng huy hiệu cho từng dòng phiên đấu giá.
            @Override
            protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                // Xóa chữ và thành phần đồ họa nếu dòng trống hoặc dữ liệu trạng thái bị null.
                if (empty || status == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                // Xóa class CSS màu cũ của badge để tránh dính màu khi TableView tái sử dụng ô (cell recycling).
                badge.getStyleClass().removeAll("status-live", "status-ended");
                // Gắn chữ và màu sắc tương ứng: đang diễn ra thì hiện badge xanh ("Đang diễn ra"),
                // ngược lại hiện badge kết thúc.
                if (isLiveStatus(status)) {
                    badge.setText("Đang diễn ra");
                    badge.getStyleClass().add("status-live");
                } else {
                    badge.setText("Đã kết thúc");
                    badge.getStyleClass().add("status-ended");
                }
                // Chỉ hiển thị node đồ họa badge (tắt text mặc định của TableCell để không bị lặp chữ).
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
                payRowButton.setMinWidth(Region.USE_PREF_SIZE);
                payRowButton.setPrefWidth(104);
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

            // Cập nhật các nút thao tác hiển thị trên từng dòng phiên đấu giá
            // tùy theo trạng thái phiên và vai trò người dùng.
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                // Ẩn thành phần đồ họa nếu dòng trống hoặc chỉ số dòng nằm ngoài danh sách dữ liệu.
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) {
                    setGraphic(null);
                    return;
                }
                // Lấy dữ liệu phiên đấu giá tại dòng hiện tại và đặt lại danh sách nút (mặc định luôn có nút "Xem").
                AuctionViewData row = getTableView().getItems().get(getIndex());
                container.getChildren().setAll(viewButton);

                // Chuẩn hóa chuỗi trạng thái và kiểm tra xem phiên đấu giá đã kết thúc hay chưa.
                String status = row.getStatus() != null ? row.getStatus().trim() : "";
                boolean isFinished = "FINISHED".equalsIgnoreCase(status)
                        || "ĐÃ KẾT THÚC".equalsIgnoreCase(status);
                viewButton.setDisable(false);
                viewButton.setText("Xem");

                // Nếu phiên đã kết thúc và người dùng hiện tại là người thắng cuộc thì hiển thị thêm nút "Thanh toán".
                boolean isWinner = currentUserId != null
                        && currentUserId.equals(row.getWinnerBidderId());
                if (isFinished && isWinner) {
                    container.getChildren().add(payRowButton);
                }

                // Nếu người dùng là Admin và phiên chưa kết thúc/bị hủy thì hiển thị thêm nút "Hủy phiên".
                if (isAdmin) {
                    if (!isEndedStatus(status)) {
                        container.getChildren().add(cancelButton);
                    }
                }
                // Hiển thị nhóm nút thao tác tương ứng vào ô hiện tại.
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

    // Chuyển đổi trạng thái tab lọc danh sách phiên đấu giá (Tất cả / Đang diễn ra / Đã kết thúc),
    // cập nhật giao diện nút tab và lọc lại bảng.
    private void setActiveFilter(AuctionFilter filter) {
        // Lưu lại chế độ lọc vừa được chọn làm trạng thái hiện hành.
        activeFilter = filter;

        // Xóa lớp CSS "active" khỏi cả 3 nút tab để đưa tất cả về trạng thái mặc định ban đầu.
        allAuctionsTab.getStyleClass().remove("active");
        liveAuctionsTab.getStyleClass().remove("active");
        endedAuctionsTab.getStyleClass().remove("active");

        // Gắn lại lớp CSS "active" cho đúng nút tab tương ứng với bộ lọc đang chọn
        // để làm nổi bật trên giao diện.
        switch (filter) {
            case ALL -> allAuctionsTab.getStyleClass().add("active");
            case LIVE -> liveAuctionsTab.getStyleClass().add("active");
            case ENDED -> endedAuctionsTab.getStyleClass().add("active");
        }
        filterAuctions(searchField.getText());
    }

    // Xử lý sự kiện đăng xuất: ngắt kết nối Socket với máy chủ
    // và điều hướng người dùng quay trở lại màn hình đăng nhập.
    @FXML
    private void handleLogout(ActionEvent event) {
        Node source = (Node) event.getSource();
        source.setDisable(true); // Tránh bấm đúp nhiều lần

        // Ngắt kết nối Socket ở luồng nền để không làm đơ giao diện JavaFX
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                AuctionGateway.getInstance().disconnect();
            } catch (Exception ignored) {
            }
        });

        try {
            ViewNavigator.open("login-view.fxml", source);
        } catch (IOException e) {
            source.setDisable(false);
            showMessage("Lỗi khi quay về màn hình đăng nhập: " + e.getMessage());
        }
    }

    // Chuyển đổi qua lại giữa giao diện Sáng (Light Mode) và Tối (Dark Mode) cho toàn bộ cửa sổ (Scene) hiện tại.
    @FXML
    private void handleToggleTheme(ActionEvent event) {
        com.auction.app.client.view.ThemeManager.toggleTheme(((Node) event.getSource()).getScene());
        updateThemeToggleIcon();
    }

    // Đồng bộ biểu tượng hiển thị trên nút chuyển giao diện: "☾" khi đang ở chế độ Tối và "☼" khi ở chế độ Sáng.
    private void updateThemeToggleIcon() {
        if (themeToggleButton != null) {
            themeToggleButton.setText(
                    com.auction.app.client.view.ThemeManager.isDarkMode() ? "☾" : "☼");
        }
    }

    // Tải lại danh sách các phiên đấu giá từ Server và cập nhật bảng hiển thị (có cơ chế chống gọi trùng lặp).
    private void refreshAuctions() {
        // Nếu đang có một yêu cầu tải dữ liệu chưa xong thì đánh dấu cờ chờ (refreshRequested) rồi thoát,
        // tránh spam request lên Server.
        if (refreshInProgress) {
            refreshRequested = true;
            return;
        }
        refreshInProgress = true;
        // Gửi yêu cầu bất đồng bộ lấy danh sách phiên đấu giá mới nhất qua Socket.
        AuctionGateway.getInstance().requestAuctions().whenComplete((auctions, error) ->
                // Đưa kết quả về luồng giao diện JavaFX (UI Thread) để cập nhật màn hình an toàn.
                javafx.application.Platform.runLater(() -> {
                    refreshInProgress = false;
                    if (error != null) {
                        // Trích xuất lỗi gốc nếu mạng gián đoạn hoặc Server phản hồi thất bại.
                        Throwable cause = error.getCause() == null ? error : error.getCause();
                        showMessage("Không thể tải dữ liệu: " + cause.getMessage());
                    } else {
                        // Lưu ánh xạ (auctionId -> currentPrice) để tra cứu nhanh giá hiện tại
                        // và chuyển đổi DTO sang dữ liệu hiển thị trên bảng.
                        auctionPrices = auctions.stream().collect(Collectors.toMap(
                                auction -> auction.auctionId(),
                                auction -> auction.currentPrice(),
                                (first, second) -> second));
                        showAuctions(AuctionDtoMapper.toViewData(auctions));
                    }
                    // Nếu trong lúc đang tải có phát sinh yêu cầu làm mới khác
                    // thì thực hiện tiếp một lần cập nhật mới nhất.
                    if (refreshRequested) {
                        refreshRequested = false;
                        refreshAuctions();
                    }
                }));
    }

    // Cập nhật danh sách gốc các phiên đấu giá, tính lại số lượng trên từng tab lọc
    // và áp dụng bộ lọc hiện tại lên bảng.
    private void showAuctions(List<AuctionViewData> auctions) {
        this.allAuctions = auctions != null ? auctions : List.of();
        updateFilterCounts();
        filterAuctions(searchField != null ? searchField.getText() : null);
    }

    // Lọc danh sách phiên đấu giá trực tiếp trên bộ nhớ (Client-side)
    // theo trạng thái tab đang chọn và từ khóa tìm kiếm.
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
                .sorted(auctionOrder())
                .toList();
        auctionTable.setItems(FXCollections.observableArrayList(filtered));
    }

    // Quy tắc sắp xếp danh sách phiên đấu giá:
    // 1. Nhóm đang hoạt động (isEndedStatus == false) luôn xếp trên nhóm đã kết thúc (isEndedStatus == true).
    // 2. Trong nhóm đang hoạt động: phiên sắp kết thúc sớm nhất (endsAt tăng dần) xếp lên trên.
    // 3. Trong nhóm đã kết thúc: phiên mới kết thúc gần nhất (endsAt giảm dần) xếp lên trên.
    private static Comparator<AuctionViewData> auctionOrder() {
        return (a, b) -> {
            boolean aEnded = isEndedStatus(a.getStatus());
            boolean bEnded = isEndedStatus(b.getStatus());
            if (aEnded != bEnded) {
                return Boolean.compare(aEnded, bEnded);
            }

            Instant aEnd = a.getEndsAt();
            Instant bEnd = b.getEndsAt();
            if (aEnd == null && bEnd == null) {
                return 0;
            }
            if (aEnd == null) {
                return 1;
            }
            if (bEnd == null) {
                return -1;
            }
            return aEnded ? bEnd.compareTo(aEnd) : aEnd.compareTo(bEnd);
        };
    }

    // Đếm số lượng phiên đấu giá theo từng nhóm trạng thái từ danh sách gốc
    // và cập nhật con số thống kê lên nhãn của các nút tab lọc.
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

    // Kiểm tra xem trạng thái phiên đấu giá có thuộc nhóm "Đang hoạt động" hay không.
    private static boolean isLiveStatus(String status) {
        return "MỞ".equalsIgnoreCase(status) || "ĐANG DIỄN RA".equalsIgnoreCase(status)
                || "OPEN".equalsIgnoreCase(status) || "RUNNING".equalsIgnoreCase(status);
    }

    // Kiểm tra xem trạng thái phiên đấu giá có thuộc nhóm
    // "Đã kết thúc" (kết thúc bình thường, đã thanh toán hoặc đã bị hủy) hay không.
    private static boolean isEndedStatus(String status) {
        return "ĐÃ KẾT THÚC".equalsIgnoreCase(status)
                || "ĐÃ THANH TOÁN".equalsIgnoreCase(status)
                || "ĐÃ HỦY".equalsIgnoreCase(status)
                || "FINISHED".equalsIgnoreCase(status)
                || "PAID".equalsIgnoreCase(status)
                || "CANCELED".equalsIgnoreCase(status);
    }

    // Hiển thị thông báo nổi (Toast notification) ở góc màn hình,
    // tự động phân loại màu sắc Lỗi/Thành công và đặt lịch tự ẩn sau 3 giây.
    private void showMessage(String message) {
        if (messageLabel == null) {
            return;
        }
        // Gán nội dung thông báo và giới hạn chiều rộng khung (420px - 520px)
        // để bố cục cân đối, không tràn màn hình.
        messageLabel.setText(message);
        messageLabel.setPrefWidth(420);
        messageLabel.setMaxWidth(520);

        // Xóa các lớp CSS trạng thái cũ trước khi gắn màu mới theo ngữ nghĩa của câu thông báo.
        messageLabel.getStyleClass().removeAll("toast-error", "toast-success");
        if (message.startsWith("Lỗi") || message.startsWith("Không thể")
                || message.startsWith("Vui lòng")) {
            messageLabel.getStyleClass().add("toast-error");
        } else {
            messageLabel.getStyleClass().add("toast-success");
        }
        messageLabel.setManaged(true);
        messageLabel.setVisible(true);

        // Khởi động lại bộ đếm 3 giây từ đầu (playFromStart)
        // để đảm bảo thông báo mới luôn hiển thị đủ thời gian ngay cả khi vừa có thông báo trước đó.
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

    // Xử lý sự kiện hủy phiên đấu giá:
    // hiển thị hộp thoại xác nhận đồng bộ giao diện trước khi gửi yêu cầu hủy phiên lên Server.
    private void handleCancelAuction(AuctionViewData auction) {
        if (auction == null) {
            return;
        }

        ButtonType closeButton = new ButtonType("Đóng", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType confirmButton = new ButtonType("Xác nhận hủy", ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> confirm = new Dialog<>();
        DialogStyler.apply(confirm, auctionTable);
        confirm.setTitle("Hủy phiên đấu giá");
        confirm.setHeaderText("Xác nhận hủy phiên đấu giá?");

        Label productLabel = new Label(auction.getProductName());
        productLabel.getStyleClass().add("pay-dialog-product");
        productLabel.setWrapText(true);
        Label metaLabel = new Label("Mã phiên: #" + auction.getAuctionId()
                + "  ·  Giá hiện tại: " + auction.getCurrentPrice());
        metaLabel.getStyleClass().add("pay-dialog-meta");
        VBox card = new VBox(6, productLabel, metaLabel);
        card.getStyleClass().add("pay-dialog-card");

        Label noteLabel = new Label("Phiên sẽ dừng ngay lập tức và không thể khôi phục.");
        noteLabel.getStyleClass().add("pay-dialog-note");
        noteLabel.setWrapText(true);

        VBox content = new VBox(10, card, noteLabel);
        content.setPrefWidth(360);
        confirm.getDialogPane().setContent(content);
        confirm.getDialogPane().getButtonTypes().setAll(closeButton, confirmButton);

        Node confirmNode = confirm.getDialogPane().lookupButton(confirmButton);
        confirmNode.getStyleClass().add("dialog-danger-btn");
        ((Button) confirmNode).setDefaultButton(true);

        confirm.showAndWait().filter(confirmButton::equals).ifPresent(ignored -> {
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
        });
    }

    // Chuyển màn hình sang phòng đấu giá chi tiết (auction-room.fxml)
    // và truyền dữ liệu phiên đấu giá cùng mức giá hiện tại cho Controller đích.
    private void showAuction(AuctionViewData auction) {
        if (auction == null) {
            return;
        }
        try {
            // Nạp tệp giao diện phòng đấu giá chi tiết thông qua FXMLLoader.
            FXMLLoader loader = new FXMLLoader(getClass().getResource(
                    "/com/auction/app/client/view/auction-room.fxml"));
            Parent room = loader.load();

            // Lấy đối tượng Controller của màn hình phòng đấu giá
            // và truyền dữ liệu khởi tạo (thông tin phiên + giá hiện tại).
            AuctionRoomController controller = loader.getController();
            controller.openAuction(auction, auctionPrices.getOrDefault(
                    auction.getAuctionId(), Double.NEGATIVE_INFINITY));

            Stage stage = (Stage) auctionTable.getScene().getWindow();
            Scene scene = stage.getScene();
            if (scene == null) {
                scene = new Scene(room);
                ThemeManager.applyCurrentTheme(scene);
                stage.setScene(scene);
            } else {
                scene.setRoot(room);
                ThemeManager.applyCurrentTheme(scene);
            }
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

        ButtonType cancelButton = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType payButton = new ButtonType("Xác nhận thanh toán", ButtonBar.ButtonData.OK_DONE);
        Dialog<ButtonType> confirm = new Dialog<>();
        DialogStyler.apply(confirm, auctionTable);
        confirm.setTitle("Xác nhận thanh toán");
        confirm.setHeaderText("Xác nhận thanh toán");

        Label productLabel = new Label(auction.getProductName());
        productLabel.getStyleClass().add("pay-dialog-product");
        productLabel.setWrapText(true);

        Label idLabel = new Label("Mã phiên: #" + auction.getAuctionId());
        idLabel.getStyleClass().add("pay-dialog-meta");

        Separator separator = new Separator();
        separator.setOpacity(0.2);

        Label priceCaption = new Label("Tổng thanh toán");
        priceCaption.getStyleClass().add("pay-dialog-meta");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label priceValue = new Label(auction.getCurrentPrice());
        priceValue.getStyleClass().add("pay-dialog-price");
        HBox priceRow = new HBox(10, priceCaption, spacer, priceValue);
        priceRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(8, productLabel, idLabel, separator, priceRow);
        card.getStyleClass().add("pay-dialog-card");

        Label noteLabel = new Label("Sau khi xác nhận, phiên sẽ chuyển sang trạng thái Đã thanh toán.");
        noteLabel.getStyleClass().add("pay-dialog-note");
        noteLabel.setWrapText(true);

        VBox content = new VBox(10, card, noteLabel);
        content.setPrefWidth(370);
        confirm.getDialogPane().setContent(content);
        confirm.getDialogPane().getButtonTypes().setAll(cancelButton, payButton);

        Node payNode = confirm.getDialogPane().lookupButton(payButton);
        ((Button) payNode).setDefaultButton(true);

        confirm.showAndWait().filter(payButton::equals).ifPresent(ignored -> {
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
        });
    }

    // Điều hướng Người bán (Seller) sang màn hình quản lý danh sách sản phẩm
    // và tạo phiên đấu giá mới.
    @FXML
    private void handleOpenSellerProducts(ActionEvent event) throws IOException {
        ViewNavigator.open("seller-product-view.fxml", (Node) event.getSource());
    }

    // Điều hướng Quản trị viên (Admin) sang màn hình quản lý tài khoản
    // và phân quyền người dùng hệ thống.
    @FXML
    private void handleAdminManageUsers(ActionEvent event) throws IOException {
        ViewNavigator.open("admin-users-view.fxml", (Node) event.getSource());
    }
}
