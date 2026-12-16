package com.auction.app.client.view;

import java.io.IOException;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Stage;

/**
 * Điều hướng giữa các màn hình FXML và giữ đồng bộ chủ đề giao diện,
 * đồng thời bảo toàn kích thước và trạng thái phóng to (Maximized) của cửa sổ.
 */
public final class ViewNavigator {
    private static final String VIEW_ROOT =
            "/com/auction/app/client/view/";

    private ViewNavigator() {
    }

    public static void open(String fxmlName, Node source) throws IOException {
        FXMLLoader loader = new FXMLLoader(
                ViewNavigator.class.getResource(VIEW_ROOT + fxmlName));
        Object loaded = loader.load();

        Stage stage = (Stage) source.getScene().getWindow();
        stage.setTitle("Đấu giá nhanh gọn");

        // Các màn hình Auth (login, signup) khai báo thẻ gốc là <Scene> kích thước cố định
        if (loaded instanceof Scene loadedScene) {
            ThemeManager.applyCurrentTheme(loadedScene);
            stage.setMaximized(false);
            stage.setScene(loadedScene);
            stage.sizeToScene();
            stage.centerOnScreen();
            return;
        }

        // Các màn hình chính sau đăng nhập giữ nguyên Scene để bảo toàn kích thước & Maximized
        Parent root = (Parent) loaded;
        Scene currentScene = stage.getScene();
        if (currentScene == null) {
            Scene scene = new Scene(root);
            ThemeManager.applyCurrentTheme(scene);
            stage.setScene(scene);
        } else {
            currentScene.setRoot(root);
            ThemeManager.applyCurrentTheme(currentScene);
        }
    }
}