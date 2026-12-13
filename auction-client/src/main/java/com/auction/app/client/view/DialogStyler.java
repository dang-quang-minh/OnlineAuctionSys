package com.auction.app.client.view;

import java.util.Objects;
import javafx.scene.Node;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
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
        }

        String themeClass = ThemeManager.isDarkMode() ? "dark-theme" : "light-theme";
        pane.getStyleClass().removeAll("light-theme", "dark-theme");
        pane.getStyleClass().addAll(themeClass, "auction-dialog");
        String stylesheet = Objects.requireNonNull(
                DialogStyler.class.getResource(STYLESHEET),
                "Application stylesheet is missing").toExternalForm();
        if (!pane.getStylesheets().contains(stylesheet)) {
            pane.getStylesheets().add(stylesheet);
        }
        pane.setMinWidth(380);
    }
}
