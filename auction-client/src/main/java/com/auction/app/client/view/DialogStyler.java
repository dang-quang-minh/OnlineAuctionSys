package com.auction.app.client.view;

import java.util.Objects;
import javafx.scene.Node;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;

/** Applies the application's theme and ownership to JavaFX dialogs. */
public final class DialogStyler {
    private static final String STYLESHEET =
            "/com/auction/app/client/view/styles.css";

    private DialogStyler() {
    }

    public static void apply(Dialog<?> dialog, Node ownerNode) {
        Objects.requireNonNull(dialog, "dialog");
        DialogPane pane = dialog.getDialogPane();
        Window owner = ownerNode == null || ownerNode.getScene() == null
                ? null : ownerNode.getScene().getWindow();
        if (owner != null) {
            dialog.initOwner(owner);
            if (owner instanceof Stage ownerStage
                    && pane.getScene() != null
                    && pane.getScene().getWindow() instanceof Stage dialogStage
                    && !ownerStage.getIcons().isEmpty()) {
                dialogStage.getIcons().setAll(ownerStage.getIcons());
            }
        }

        boolean darkMode = ThemeManager.isDarkMode();
        String themeClass = darkMode ? "dark-theme" : "light-theme";
        pane.getStyleClass().removeAll("light-theme", "dark-theme");
        pane.getStyleClass().addAll(themeClass, "auction-dialog");
        if (pane.getScene() != null) {
            pane.getScene().setFill(darkMode ? Color.web("#0f172a") : Color.web("#fffefd"));
        }
        String stylesheet = Objects.requireNonNull(
                DialogStyler.class.getResource(STYLESHEET),
                "Application stylesheet is missing").toExternalForm();
        if (!pane.getStylesheets().contains(stylesheet)) {
            pane.getStylesheets().add(stylesheet);
        }
        pane.setMinWidth(380);
    }
}
