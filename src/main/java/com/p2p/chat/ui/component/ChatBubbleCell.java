package com.p2p.chat.ui.component;

import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.MessageType;
import com.p2p.chat.ui.util.FormatUtils;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.util.Duration;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Custom virtualized ListCell rendering P2P chat bubbles:
 * - Sent (right) vs Received (left) vs System (center)
 * - Rounded image thumbnails (click to preview)
 * - Inline mini voice player (click-to-play via MediaPlayer)
 * - File / Folder ZIP cards with Preview and Open actions
 */
public final class ChatBubbleCell extends ListCell<ChatMessage> {

    private static final Logger log = LoggerFactory.getLogger(ChatBubbleCell.class);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private final Supplier<String> localPeerIdSupplier;
    private final Consumer<Path> onPreviewFile;
    private final Consumer<Path> onOpenFile;

    private MediaPlayer activeVoicePlayer;

    public ChatBubbleCell(
            Supplier<String> localPeerIdSupplier,
            Consumer<Path> onPreviewFile,
            Consumer<Path> onOpenFile
    ) {
        this.localPeerIdSupplier = localPeerIdSupplier;
        this.onPreviewFile = onPreviewFile;
        this.onOpenFile = onOpenFile;
    }

    @Override
    protected void updateItem(ChatMessage msg, boolean empty) {
        super.updateItem(msg, empty);
        disposeVoicePlayer();

        if (empty || msg == null) {
            setGraphic(null);
            setText(null);
            return;
        }

        if (msg.type() == MessageType.SYSTEM) {
            HBox row = new HBox();
            row.setAlignment(Pos.CENTER);
            Label sysLbl = new Label(msg.textContent());
            sysLbl.getStyleClass().add("system-pill");
            sysLbl.setWrapText(true);
            row.getChildren().add(sysLbl);
            setGraphic(row);
            setText(null);
            return;
        }

        String localId = localPeerIdSupplier.get();
        boolean isSelf = localId != null && localId.equals(msg.senderId());

        HBox row = new HBox();
        row.setAlignment(isSelf ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
        row.setFillHeight(false);

        VBox bubble = new VBox(6);
        bubble.setMaxWidth(440);

        List<String> iconOnlyTokens = msg.type() == MessageType.TEXT ? parseIconOnlyTokens(msg.textContent()) : List.of();
        boolean isBigIconBubble = !iconOnlyTokens.isEmpty() && iconOnlyTokens.size() <= 3;
        if (isBigIconBubble) {
            bubble.getStyleClass().add("chat-bubble-sticker");
        } else {
            bubble.getStyleClass().addAll("chat-bubble", isSelf ? "chat-bubble-self" : "chat-bubble-peer");
        }

        // Header: sender name (for incoming) + timestamp
        HBox metaRow = new HBox(8);
        metaRow.setAlignment(Pos.CENTER_LEFT);
        if (!isSelf) {
            Label senderLbl = new Label(msg.senderName() != null ? msg.senderName() : msg.senderId());
            senderLbl.getStyleClass().add("bubble-sender");
            metaRow.getChildren().add(senderLbl);
        }
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label timeLbl = new Label(TIME_FMT.format(msg.timestamp()));
        timeLbl.getStyleClass().add(isSelf && !isBigIconBubble ? "bubble-time-self" : "muted-text");
        metaRow.getChildren().addAll(spacer, timeLbl);
        bubble.getChildren().add(metaRow);

        switch (msg.type()) {
            case TEXT -> {
                if (isBigIconBubble) {
                    HBox iconsRow = new HBox(8);
                    iconsRow.setAlignment(isSelf ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
                    for (String token : iconOnlyTokens) {
                        iconsRow.getChildren().add(MessengerIconFactory.createIcon(token, 46));
                    }
                    bubble.getChildren().add(iconsRow);
                } else {
                    bubble.getChildren().add(buildRichTextContent(msg.textContent(), isSelf));
                }
            }
            case IMAGE -> bubble.getChildren().add(buildImageContent(msg, isSelf));
            case VOICE -> bubble.getChildren().add(buildVoiceContent(msg, isSelf));
            case FILE, FOLDER_ZIP -> bubble.getChildren().add(buildFileCard(msg, isSelf));
            case SYSTEM -> { }
        }

        row.getChildren().add(bubble);
        setGraphic(row);
        setText(null);
    }

    private VBox buildImageContent(ChatMessage msg, boolean isSelf) {
        VBox box = new VBox(6);
        Path path = msg.attachmentPath() != null ? Path.of(msg.attachmentPath()) : null;

        if (path != null && Files.exists(path)) {
            Image img = new Image(path.toUri().toString(), 240, 180, true, true, true);
            ImageView iv = new ImageView(img);
            iv.setFitWidth(240);
            iv.setPreserveRatio(true);

            Rectangle clip = new Rectangle(240, 170);
            clip.setArcWidth(12);
            clip.setArcHeight(12);
            iv.setClip(clip);
            iv.setCursor(Cursor.HAND);
            Tooltip.install(iv, new Tooltip("Click to inspect in Live Media Preview"));
            iv.setOnMouseClicked(e -> {
                if (onPreviewFile != null) {
                    onPreviewFile.accept(path);
                }
            });
            box.getChildren().add(iv);
        }

        String caption = msg.attachmentName() != null ? msg.attachmentName() : "Image";
        Label nameLbl = new Label(caption);
        nameLbl.getStyleClass().add(isSelf ? "bubble-time-self" : "muted-text");
        box.getChildren().add(nameLbl);
        return box;
    }

    private HBox buildVoiceContent(ChatMessage msg, boolean isSelf) {
        HBox card = new HBox(10);
        card.setAlignment(Pos.CENTER_LEFT);
        card.getStyleClass().add("voice-bubble-card");

        Button playBtn = new Button();
        FontIcon playIcon = new FontIcon(Feather.PLAY);
        playBtn.setGraphic(playIcon);
        playBtn.getStyleClass().add("icon-button");
        playBtn.setTooltip(new Tooltip("Play / Pause voice note"));

        ProgressBar progress = new ProgressBar(0);
        progress.setPrefWidth(130);
        progress.getStyleClass().add("transfer-progress");

        Label durationLbl = new Label(FormatUtils.formatEta(msg.voiceDurationSeconds()));
        durationLbl.getStyleClass().add(isSelf ? "bubble-time-self" : "muted-text");

        Path audioPath = msg.attachmentPath() != null ? Path.of(msg.attachmentPath()) : null;
        playBtn.setDisable(audioPath == null || !Files.exists(audioPath));

        playBtn.setOnAction(e -> {
            if (audioPath == null || !Files.exists(audioPath)) {
                return;
            }
            if (activeVoicePlayer == null) {
                try {
                    Media media = new Media(audioPath.toUri().toString());
                    activeVoicePlayer = new MediaPlayer(media);
                    activeVoicePlayer.currentTimeProperty().addListener((obs, oldT, newT) -> {
                        Duration total = activeVoicePlayer.getTotalDuration();
                        if (total != null && total.toMillis() > 0) {
                            progress.setProgress(newT.toMillis() / total.toMillis());
                        }
                    });
                    activeVoicePlayer.setOnEndOfMedia(() -> {
                        activeVoicePlayer.stop();
                        progress.setProgress(0);
                        playIcon.setIconCode(Feather.PLAY);
                    });
                } catch (Exception ex) {
                    log.warn("Unable to play voice note {}: {}", audioPath, ex.getMessage());
                    return;
                }
            }

            if (activeVoicePlayer.getStatus() == MediaPlayer.Status.PLAYING) {
                activeVoicePlayer.pause();
                playIcon.setIconCode(Feather.PLAY);
            } else {
                activeVoicePlayer.play();
                playIcon.setIconCode(Feather.PAUSE);
            }
        });

        card.getChildren().addAll(playBtn, progress, durationLbl);
        return card;
    }

    private VBox buildFileCard(ChatMessage msg, boolean isSelf) {
        VBox card = new VBox(6);
        card.getStyleClass().add("file-bubble-card");

        HBox top = new HBox(8);
        top.setAlignment(Pos.CENTER_LEFT);
        FontIcon icon = new FontIcon(msg.type() == MessageType.FOLDER_ZIP ? Feather.ARCHIVE : Feather.FILE);
        icon.setIconSize(16);

        VBox info = new VBox(2);
        HBox.setHgrow(info, Priority.ALWAYS);
        Label nameLbl = new Label(msg.attachmentName() != null ? msg.attachmentName() : "Attachment");
        nameLbl.getStyleClass().add(isSelf ? "bubble-text-self" : "primary-text");
        Label sizeLbl = new Label(FormatUtils.formatBytes(msg.attachmentSizeBytes()));
        sizeLbl.getStyleClass().add(isSelf ? "bubble-time-self" : "muted-text");
        info.getChildren().addAll(nameLbl, sizeLbl);

        top.getChildren().addAll(icon, info);

        Path path = msg.attachmentPath() != null ? Path.of(msg.attachmentPath()) : null;
        boolean exists = path != null && Files.exists(path);

        HBox actions = new HBox(8);
        Button previewBtn = new Button("Preview");
        previewBtn.setGraphic(new FontIcon(Feather.EYE));
        previewBtn.getStyleClass().add("secondary-button");
        previewBtn.setDisable(!exists);
        previewBtn.setOnAction(e -> {
            if (path != null && onPreviewFile != null) {
                onPreviewFile.accept(path);
            }
        });

        Button openBtn = new Button("Open");
        openBtn.setGraphic(new FontIcon(Feather.FOLDER));
        openBtn.getStyleClass().add("secondary-button");
        openBtn.setDisable(!exists);
        openBtn.setOnAction(e -> {
            if (path != null && onOpenFile != null) {
                onOpenFile.accept(path);
            }
        });

        actions.getChildren().addAll(previewBtn, openBtn);
        card.getChildren().addAll(top, actions);
        return card;
    }

    private javafx.scene.Node buildRichTextContent(String rawText, boolean isSelf) {
        if (rawText == null || rawText.isEmpty()) {
            return new Label("");
        }
        boolean hasAnyIcon = MessengerIconFactory.getSupportedIcons().stream()
                .anyMatch(def -> rawText.contains(def.token()));
        if (!hasAnyIcon) {
            Label textLbl = new Label(rawText);
            textLbl.setWrapText(true);
            textLbl.getStyleClass().add(isSelf ? "bubble-text-self" : "bubble-text");
            return textLbl;
        }

        TextFlow flow = new TextFlow();
        int idx = 0;
        StringBuilder textBuf = new StringBuilder();
        while (idx < rawText.length()) {
            String matched = matchTokenAt(rawText, idx);
            if (matched != null) {
                if (!textBuf.isEmpty()) {
                    flow.getChildren().add(createStyledText(textBuf.toString(), isSelf));
                    textBuf.setLength(0);
                }
                flow.getChildren().add(MessengerIconFactory.createIcon(matched, 20));
                idx += matched.length();
            } else {
                textBuf.append(rawText.charAt(idx));
                idx++;
            }
        }
        if (!textBuf.isEmpty()) {
            flow.getChildren().add(createStyledText(textBuf.toString(), isSelf));
        }
        return flow;
    }

    private Text createStyledText(String content, boolean isSelf) {
        Text t = new Text(content);
        t.getStyleClass().add(isSelf ? "bubble-text-self-fill" : "bubble-text-fill");
        return t;
    }

    private List<String> parseIconOnlyTokens(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        int idx = 0;
        while (idx < rawText.length()) {
            char ch = rawText.charAt(idx);
            if (Character.isWhitespace(ch)) {
                idx++;
                continue;
            }
            String matched = matchTokenAt(rawText, idx);
            if (matched == null) {
                return List.of();
            }
            tokens.add(matched);
            idx += matched.length();
        }
        return tokens;
    }

    private String matchTokenAt(String text, int index) {
        for (var def : MessengerIconFactory.getSupportedIcons()) {
            String token = def.token();
            if (text.startsWith(token, index)) {
                return token;
            }
        }
        return null;
    }

    private void disposeVoicePlayer() {
        if (activeVoicePlayer != null) {
            activeVoicePlayer.stop();
            activeVoicePlayer.dispose();
            activeVoicePlayer = null;
        }
    }
}

