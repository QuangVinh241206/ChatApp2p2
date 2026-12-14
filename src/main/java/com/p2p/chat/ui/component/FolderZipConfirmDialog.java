package com.p2p.chat.ui.component;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Confirmation modal shown when the user drops or selects one or more folders
 * so they can confirm on-the-fly ZIP compression before P2P transfer.
 */
public final class FolderZipConfirmDialog extends Dialog<Boolean> {

    private FolderZipConfirmDialog(Window owner, String targetName, List<Path> paths) {
        if (owner != null) {
            initOwner(owner);
        }
        setTitle("Confirm Folder Compression & Transfer");
        setHeaderText(null);

        ButtonType sendBtnType = new ButtonType("Compress & Send", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(sendBtnType, ButtonType.CANCEL);

        VBox content = new VBox(12);
        content.setPadding(new Insets(18, 20, 10, 20));
        content.setPrefWidth(420);

        HBox titleRow = new HBox(10);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(Feather.ARCHIVE);
        icon.setIconSize(18);
        Label title = new Label("Compress Folder(s) On-the-Fly?");
        title.getStyleClass().add("chat-title");
        titleRow.getChildren().addAll(icon, title);

        long folderCount = paths.stream().filter(Files::isDirectory).count();
        long fileCount = paths.size() - folderCount;
        Label subtitle = new Label(String.format(
                "Sending %d folder(s) and %d file(s) to %s. Folders will be streamed as ZIP archives without blocking.",
                folderCount, fileCount, targetName));
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);

        ListView<String> itemsList = new ListView<>();
        itemsList.setPrefHeight(130);
        itemsList.getStyleClass().add("sidebar-list");
        for (Path p : paths) {
            String prefix = Files.isDirectory(p) ? "[Folder] " : "[File] ";
            itemsList.getItems().add(prefix + p.getFileName());
        }

        content.getChildren().addAll(titleRow, subtitle, itemsList);
        getDialogPane().setContent(content);

        Button okBtn = (Button) getDialogPane().lookupButton(sendBtnType);
        okBtn.getStyleClass().add("primary-button");

        setResultConverter(btn -> btn == sendBtnType);
    }

    public static boolean confirm(Window owner, String targetName, List<Path> paths) {
        FolderZipConfirmDialog dialog = new FolderZipConfirmDialog(owner, targetName, paths);
        return dialog.showAndWait().orElse(false);
    }
}

