package com.p2p.chat.ui.component;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Frontend-owned Live Media Preview component for inspecting images, audio/voice, video, or text files.
 * TODO [Frontend]: Integrate JavaFX MediaView/MediaPlayer for video/audio scrubbing and text snippet viewer.
 */
public final class LiveMediaPreviewPane extends VBox {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");

    private final Label titleLabel = new Label("Live Media Preview");
    private final StackPane previewHost = new StackPane();
    private final Label emptyLabel = new Label("Select an image, voice clip, video, or text file to preview.");

    public LiveMediaPreviewPane() {
        setSpacing(10);
        getStyleClass().add("media-preview-pane");
        titleLabel.getStyleClass().add("panel-title");
        previewHost.setMinHeight(180);
        previewHost.setAlignment(Pos.CENTER);
        previewHost.getStyleClass().add("preview-host");
        previewHost.getChildren().add(emptyLabel);
        getChildren().addAll(titleLabel, previewHost);
    }

    public void previewFile(Path filePath) {
        previewHost.getChildren().clear();
        if (filePath == null || !Files.exists(filePath)) {
            previewHost.getChildren().add(emptyLabel);
            return;
        }
        String name = filePath.getFileName().toString().toLowerCase();
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "";
        titleLabel.setText("Preview: " + filePath.getFileName());

        if (IMAGE_EXTENSIONS.contains(ext)) {
            ImageView imageView = new ImageView(new Image(filePath.toUri().toString(), 260, 200, true, true));
            previewHost.getChildren().add(imageView);
        } else {
            Label info = new Label("Ready to preview (" + ext.toUpperCase() + "): " + filePath.getFileName());
            info.setWrapText(true);
            previewHost.getChildren().add(info);
        }
    }
}
