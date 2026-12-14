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
    @Override
    public void start(Stage stage) throws IOException {
        FXMLLoader fxmlLoader = new FXMLLoader(
                HelloApplication.class.getResource("/com/auction/app/client/view/login-view.fxml"));
        Object loaded = fxmlLoader.load();
        Scene scene = loaded instanceof Scene s ? s : new Scene((Parent) loaded);
        ThemeManager.applyCurrentTheme(scene);
        stage.setTitle("Đấu giá nhanh gọn");
        stage.getIcons().add(createApplicationIcon());
        stage.setScene(scene);
        stage.setMinWidth(960);
        stage.setMinHeight(600);
        stage.show();
    }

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
