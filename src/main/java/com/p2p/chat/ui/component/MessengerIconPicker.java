package com.p2p.chat.ui.component;

import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;

import java.util.List;
import java.util.function.Consumer;

/**
 * Messenger-style colorful icon picker popup.
 * Single click inserts the icon into the composer; double-click sends immediately.
 */
public final class MessengerIconPicker extends Popup {

    private static final int COLUMNS = 6;

    public MessengerIconPicker(Consumer<String> onInsertToken, Consumer<String> onSendToken) {
        setAutoHide(true);
        setHideOnEscape(true);

        VBox card = new VBox(10);
        card.setPadding(new Insets(12));
        card.getStyleClass().add("icon-picker-popup");

        Label title = new Label("Messenger Icons");
        title.getStyleClass().add("section-header");

        GridPane grid = new GridPane();
        grid.setHgap(6);
        grid.setVgap(6);
        grid.setAlignment(Pos.CENTER);

        List<MessengerIconFactory.IconDef> icons = MessengerIconFactory.getSupportedIcons();
        for (int i = 0; i < icons.size(); i++) {
            MessengerIconFactory.IconDef def = icons.get(i);
            Button btn = new Button();
            btn.setGraphic(MessengerIconFactory.createIcon(def.token(), 28));
            btn.getStyleClass().add("icon-picker-tile");
            btn.setTooltip(new Tooltip(def.label()));
            btn.setAccessibleText(def.label());
            btn.setOnMouseClicked(e -> {
                if (e.getClickCount() >= 2) {
                    if (onSendToken != null) {
                        onSendToken.accept(def.token());
                    }
                    hide();
                } else if (onInsertToken != null) {
                    onInsertToken.accept(def.token());
                }
            });
            grid.add(btn, i % COLUMNS, i / COLUMNS);
        }

        Label hint = new Label("Click to insert • Double-click to send");
        hint.getStyleClass().add("muted-text");
        hint.setStyle("-fx-font-size: 11px;");

        card.getChildren().addAll(title, grid, hint);
        getContent().add(card);
    }

    public void showAbove(Node anchor) {
        if (anchor == null || anchor.getScene() == null || anchor.getScene().getWindow() == null) {
            return;
        }
        if (isShowing()) {
            hide();
            return;
        }
        Bounds bounds = anchor.localToScreen(anchor.getBoundsInLocal());
        show(anchor, bounds.getMinX() - 40, bounds.getMinY() - 235);
    }
}

