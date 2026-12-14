package com.p2p.chat.ui.component;

import com.p2p.chat.ui.util.FormatUtils;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Frontend-owned Live Media Preview component supporting:
 * - Images with zoom/reset controls
 * - Video (MediaView + MediaPlayer + seekbar)
 * - Audio / Voice notes (MediaPlayer + seekbar)
 * - Text / Code / JSON snippets (async read, capped to 64 KB)
 */
public final class LiveMediaPreviewPane extends VBox {

    private static final Logger log = LoggerFactory.getLogger(LiveMediaPreviewPane.class);

    private static final Set<String> IMAGE_EXT = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp");
    private static final Set<String> VIDEO_EXT = Set.of("mp4", "m4v", "flv", "mov");
    private static final Set<String> AUDIO_EXT = Set.of("wav", "mp3", "aac", "m4a");
    private static final Set<String> TEXT_EXT = Set.of(
            "txt", "md", "json", "xml", "java", "py", "js", "ts", "css",
            "log", "csv", "properties", "yml", "yaml", "html", "fxml"
    );
    private static final int MAX_TEXT_PREVIEW_BYTES = 64 * 1024;

    private final Label titleLabel = new Label("LIVE MEDIA PREVIEW");
    private final Label fileNameLabel = new Label("Idle");
    private final StackPane previewHost = new StackPane();
    private final Label emptyLabel = new Label("Select an image, voice/audio clip, video, or text file to preview.");

    private MediaPlayer activeMediaPlayer;
    private double imageZoom = 1.0;

    public LiveMediaPreviewPane() {
        setSpacing(8);
        getStyleClass().add("media-preview-pane");

        HBox header = new HBox(8);
        header.setAlignment(Pos.CENTER_LEFT);
        titleLabel.getStyleClass().add("section-header");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        fileNameLabel.getStyleClass().add("muted-text");
        header.getChildren().addAll(titleLabel, spacer, fileNameLabel);

        previewHost.setMinHeight(195);
        previewHost.setPrefHeight(210);
        previewHost.setAlignment(Pos.CENTER);
        previewHost.getStyleClass().add("preview-host");

        emptyLabel.getStyleClass().add("muted-text");
        emptyLabel.setWrapText(true);
        previewHost.getChildren().add(emptyLabel);

        getChildren().addAll(header, previewHost);
    }

    public void previewFile(Path filePath) {
        disposeMediaPlayer();
        previewHost.getChildren().clear();

        if (filePath == null || !Files.exists(filePath)) {
            fileNameLabel.setText("Idle");
            previewHost.getChildren().add(emptyLabel);
            return;
        }

        String name = filePath.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        String ext = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : "";
        fileNameLabel.setText(name);

        if (IMAGE_EXT.contains(ext)) {
            renderImagePreview(filePath);
        } else if (VIDEO_EXT.contains(ext)) {
            renderMediaPreview(filePath, true);
        } else if (AUDIO_EXT.contains(ext)) {
            renderMediaPreview(filePath, false);
        } else if (TEXT_EXT.contains(ext)) {
            renderTextPreview(filePath);
        } else {
            VBox infoBox = new VBox(6);
            infoBox.setAlignment(Pos.CENTER);
            infoBox.getChildren().addAll(
                    new FontIcon(Feather.FILE),
                    new Label(name),
                    createMutedLabel("Binary / ." + ext + " file")
            );
            previewHost.getChildren().add(infoBox);
        }
    }

    private void renderImagePreview(Path filePath) {
        imageZoom = 1.0;
        Image image = new Image(filePath.toUri().toString(), true);
        ImageView imageView = new ImageView(image);
        imageView.setPreserveRatio(true);
        imageView.setFitWidth(240);

        ScrollPane scroller = new ScrollPane(new StackPane(imageView));
        scroller.setFitToWidth(true);
        scroller.setFitToHeight(true);
        scroller.setStyle("-fx-background-color: transparent;");
        VBox.setVgrow(scroller, Priority.ALWAYS);

        Button zoomOutBtn = new Button();
        zoomOutBtn.setGraphic(new FontIcon(Feather.ZOOM_OUT));
        zoomOutBtn.getStyleClass().add("icon-button");
        zoomOutBtn.setTooltip(new Tooltip("Zoom Out"));
        zoomOutBtn.setOnAction(e -> {
            imageZoom = Math.max(0.4, imageZoom - 0.25);
            imageView.setFitWidth(240 * imageZoom);
        });

        Button resetBtn = new Button("100%");
        resetBtn.getStyleClass().add("secondary-button");
        resetBtn.setOnAction(e -> {
            imageZoom = 1.0;
            imageView.setFitWidth(240);
        });

        Button zoomInBtn = new Button();
        zoomInBtn.setGraphic(new FontIcon(Feather.ZOOM_IN));
        zoomInBtn.getStyleClass().add("icon-button");
        zoomInBtn.setTooltip(new Tooltip("Zoom In"));
        zoomInBtn.setOnAction(e -> {
            imageZoom = Math.min(3.0, imageZoom + 0.25);
            imageView.setFitWidth(240 * imageZoom);
        });

        HBox controls = new HBox(6, zoomOutBtn, resetBtn, zoomInBtn);
        controls.setAlignment(Pos.CENTER);

        VBox container = new VBox(6, scroller, controls);
        container.setAlignment(Pos.CENTER);
        previewHost.getChildren().add(container);
    }

    private void renderMediaPreview(Path filePath, boolean isVideo) {
        try {
            Media media = new Media(filePath.toUri().toString());
            activeMediaPlayer = new MediaPlayer(media);
        } catch (Exception ex) {
            log.warn("Failed to initialize media preview for {}: {}", filePath, ex.getMessage());
            previewHost.getChildren().add(createMutedLabel("Unable to decode media: " + ex.getMessage()));
            return;
        }

        VBox box = new VBox(8);
        box.setAlignment(Pos.CENTER);

        if (isVideo) {
            MediaView mediaView = new MediaView(activeMediaPlayer);
            mediaView.setFitWidth(260);
            mediaView.setFitHeight(140);
            mediaView.setPreserveRatio(true);
            box.getChildren().add(mediaView);
        } else {
            FontIcon audioIcon = new FontIcon(Feather.VOLUME_2);
            audioIcon.setIconSize(28);
            Label audioLbl = createMutedLabel(filePath.getFileName().toString());
            box.getChildren().addAll(audioIcon, audioLbl);
        }

        Button playPauseBtn = new Button();
        FontIcon playIcon = new FontIcon(Feather.PLAY);
        playPauseBtn.setGraphic(playIcon);
        playPauseBtn.getStyleClass().add("primary-button");

        Slider seekSlider = new Slider(0, 1, 0);
        HBox.setHgrow(seekSlider, Priority.ALWAYS);

        Label timeLbl = createMutedLabel("0:00");

        activeMediaPlayer.setOnReady(() -> {
            Duration total = activeMediaPlayer.getTotalDuration();
            if (total != null && total.toSeconds() > 0) {
                seekSlider.setMax(total.toSeconds());
                timeLbl.setText(FormatUtils.formatEta((long) total.toSeconds()));
            }
        });

        activeMediaPlayer.currentTimeProperty().addListener((obs, oldT, newT) -> {
            if (!seekSlider.isValueChanging() && newT != null) {
                seekSlider.setValue(newT.toSeconds());
            }
        });

        seekSlider.valueChangingProperty().addListener((obs, wasChanging, isChanging) -> {
            if (!isChanging && activeMediaPlayer != null) {
                activeMediaPlayer.seek(Duration.seconds(seekSlider.getValue()));
            }
        });

        activeMediaPlayer.setOnEndOfMedia(() -> {
            activeMediaPlayer.stop();
            playIcon.setIconCode(Feather.PLAY);
            seekSlider.setValue(0);
        });

        playPauseBtn.setOnAction(e -> {
            if (activeMediaPlayer == null) {
                return;
            }
            if (activeMediaPlayer.getStatus() == MediaPlayer.Status.PLAYING) {
                activeMediaPlayer.pause();
                playIcon.setIconCode(Feather.PLAY);
            } else {
                activeMediaPlayer.play();
                playIcon.setIconCode(Feather.PAUSE);
            }
        });

        HBox controls = new HBox(8, playPauseBtn, seekSlider, timeLbl);
        controls.setAlignment(Pos.CENTER_LEFT);
        box.getChildren().add(controls);
        previewHost.getChildren().add(box);
    }

    private void renderTextPreview(Path filePath) {
        TextArea textArea = new TextArea("Loading snippet...");
        textArea.setEditable(false);
        textArea.setWrapText(false);
        textArea.setStyle("-fx-font-family: 'JetBrains Mono', 'Consolas', monospace; -fx-font-size: 11px;");
        textArea.setPrefHeight(185);
        previewHost.getChildren().add(textArea);

        Thread.ofVirtual().start(() -> {
            try (InputStream is = Files.newInputStream(filePath)) {
                byte[] buf = is.readNBytes(MAX_TEXT_PREVIEW_BYTES);
                String content = new String(buf, StandardCharsets.UTF_8);
                if (Files.size(filePath) > MAX_TEXT_PREVIEW_BYTES) {
                    content += "\n\n... (truncated at 64 KB) ...";
                }
                String finalText = content;
                Platform.runLater(() -> textArea.setText(finalText));
            } catch (IOException ex) {
                Platform.runLater(() -> textArea.setText("Error reading file: " + ex.getMessage()));
            }
        });
    }

    private Label createMutedLabel(String text) {
        Label lbl = new Label(text);
        lbl.getStyleClass().add("muted-text");
        lbl.setWrapText(true);
        return lbl;
    }

    public void disposeMediaPlayer() {
        if (activeMediaPlayer != null) {
            activeMediaPlayer.stop();
            activeMediaPlayer.dispose();
            activeMediaPlayer = null;
        }
    }
}
