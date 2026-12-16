package com.auction.app.client;

import com.auction.app.client.view.ThemeManager;
import java.io.IOException;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.geometry.VPos;
import javafx.scene.SnapshotParameters;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import javafx.stage.Stage;

public class HelloApplication extends Application {
    // Điểm khởi chạy giao diện chính của ứng dụng JavaFX:
    // nạp màn hình đăng nhập ban đầu,
    // áp dụng giao diện chủ đề (theme),
    // cấu hình cửa sổ và hiển thị lên màn hình.
    @Override
    public void start(Stage stage) throws IOException {
        // 1. Nạp tệp thiết kế giao diện FXML của màn hình đăng nhập từ thư mục resources.
        FXMLLoader fxmlLoader = new FXMLLoader(
                HelloApplication.class.getResource("/com/auction/app/client/view/login-view.fxml"));
        Object loaded = fxmlLoader.load();
        // 2. Xử lý linh hoạt phần tử gốc (Root Node) của FXML:
        // dùng trực tiếp nếu FXML khai báo thẻ <Scene>,
        // ngược lại bọc đối tượng Parent vào một Scene mới.
        Scene scene = loaded instanceof Scene s ? s : new Scene((Parent) loaded);
        // 3. Áp dụng bảng màu / giao diện chủ đề (Light/Dark Theme) hiện hành cho Scene trước khi hiển thị
        // để tránh bị chớp màu mặc định.
        ThemeManager.applyCurrentTheme(scene);
        // 4. Thiết lập tiêu đề cửa sổ,
        // biểu tượng ứng dụng trên thanh tác vụ (Taskbar/Titlebar)
        // và kích thước tối thiểu để giao diện không bị vỡ bố cục.
        stage.setTitle("Đấu giá nhanh gọn");
        stage.getIcons().add(createApplicationIcon());
        stage.setScene(scene);
        stage.setMinWidth(960);
        stage.setMinHeight(600);
        // 5. Hiển thị cửa sổ chính của ứng dụng.
        stage.show();
    }

    // Tạo biểu tượng ứng dụng (App Icon) 64x64 pixel bằng cách vẽ trực tiếp ký tự Emoji lên Canvas
    // và chụp lại thành ảnh Image (không cần phụ thuộc tệp .png/.ico bên ngoài).
    private static Image createApplicationIcon() {
        Canvas canvas = new Canvas(64, 64);
        GraphicsContext graphics = canvas.getGraphicsContext2D();
        graphics.setFont(Font.font("Segoe UI Emoji", 52));
        graphics.setTextAlign(TextAlignment.CENTER);
        graphics.setTextBaseline(VPos.CENTER);
        graphics.fillText("💸", 32, 32, 60);
        return canvas.snapshot(new SnapshotParameters(), new WritableImage(64, 64));
    }
}
