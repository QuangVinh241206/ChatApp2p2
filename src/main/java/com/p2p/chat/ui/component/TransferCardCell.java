package com.p2p.chat.ui.component;

import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.ui.util.FormatUtils;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.function.Consumer;

/**
 * Custom virtualized ListCell rendering a modern P2P Transfer Card
 * with smooth progress bar, speed (MB/s), ETA, status badge, and Pause/Resume/Cancel controls.
 */
public final class TransferCardCell extends ListCell<FileTransferTask> {

    private final Consumer<String> onPause;
    private final Consumer<String> onResume;
    private final Consumer<String> onCancel;

    private final VBox card = new VBox(6);
    private final FontIcon directionIcon = new FontIcon(Feather.ARROW_UP_RIGHT);
    private final Label fileNameLabel = new Label();
    private final Label statusBadge = new Label();
    private final Label targetLabel = new Label();
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Label percentLabel = new Label();
    private final Label metricsLabel = new Label();

    private final Button pauseBtn = new Button();
    private final Button resumeBtn = new Button();
    private final Button cancelBtn = new Button();

    private String currentTransferId;

    public TransferCardCell(Consumer<String> onPause, Consumer<String> onResume, Consumer<String> onCancel) {
        this.onPause = onPause;
        this.onResume = onResume;
        this.onCancel = onCancel;

        card.getStyleClass().add("transfer-card");

        // Top row: direction icon, file name, status badge
        HBox topRow = new HBox(6);
        topRow.setAlignment(Pos.CENTER_LEFT);
        directionIcon.setIconSize(14);

        fileNameLabel.getStyleClass().add("primary-text");
        fileNameLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(fileNameLabel, Priority.ALWAYS);

        statusBadge.getStyleClass().add("status-pill");
        topRow.getChildren().addAll(directionIcon, fileNameLabel, statusBadge);

        // Target / folder info
        targetLabel.getStyleClass().add("muted-text");

        // Progress bar + percentage
        HBox progressRow = new HBox(8);
        progressRow.setAlignment(Pos.CENTER_LEFT);
        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.getStyleClass().add("transfer-progress");
        HBox.setHgrow(progressBar, Priority.ALWAYS);
        percentLabel.getStyleClass().add("muted-text");
        percentLabel.setMinWidth(36);
        percentLabel.setAlignment(Pos.CENTER_RIGHT);
        progressRow.getChildren().addAll(progressBar, percentLabel);

        // Bottom row: metrics (size, speed, ETA) + action buttons
        HBox bottomRow = new HBox(6);
        bottomRow.setAlignment(Pos.CENTER_LEFT);
        metricsLabel.getStyleClass().add("muted-text");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        pauseBtn.setGraphic(new FontIcon(Feather.PAUSE));
        pauseBtn.getStyleClass().add("icon-button");
        pauseBtn.setTooltip(new Tooltip("Pause transfer"));
        pauseBtn.setAccessibleText("Pause transfer");
        pauseBtn.setOnAction(e -> {
            if (currentTransferId != null && this.onPause != null) {
                this.onPause.accept(currentTransferId);
            }
        });

        resumeBtn.setGraphic(new FontIcon(Feather.PLAY));
        resumeBtn.getStyleClass().add("icon-button");
        resumeBtn.setTooltip(new Tooltip("Resume transfer"));
        resumeBtn.setAccessibleText("Resume transfer");
        resumeBtn.setOnAction(e -> {
            if (currentTransferId != null && this.onResume != null) {
                this.onResume.accept(currentTransferId);
            }
        });

        cancelBtn.setGraphic(new FontIcon(Feather.X));
        cancelBtn.getStyleClass().add("icon-button");
        cancelBtn.setTooltip(new Tooltip("Cancel transfer"));
        cancelBtn.setAccessibleText("Cancel transfer");
        cancelBtn.setOnAction(e -> {
            if (currentTransferId != null && this.onCancel != null) {
                this.onCancel.accept(currentTransferId);
            }
        });

        bottomRow.getChildren().addAll(metricsLabel, spacer, pauseBtn, resumeBtn, cancelBtn);
        card.getChildren().addAll(topRow, targetLabel, progressRow, bottomRow);
    }

    @Override
    protected void updateItem(FileTransferTask task, boolean empty) {
        super.updateItem(task, empty);
        if (empty || task == null) {
            currentTransferId = null;
            setGraphic(null);
            setText(null);
            return;
        }

        currentTransferId = task.transferId();

        directionIcon.setIconCode(task.direction() == TransferDirection.RECEIVE
                ? Feather.ARROW_DOWN_LEFT
                : Feather.ARROW_UP_RIGHT);

        String displayFile = task.zippedFolder() ? "[ZIP] " + task.fileName() : task.fileName();
        fileNameLabel.setText(displayFile);
        fileNameLabel.setTooltip(new Tooltip(task.fileName()));

        String targetPrefix = task.direction() == TransferDirection.RECEIVE ? "From " : "To ";
        String targetName = task.targetDisplayName() != null && !task.targetDisplayName().isBlank()
                ? task.targetDisplayName()
                : task.targetId();
        targetLabel.setText(targetPrefix + targetName);

        applyStatusBadge(task);

        double progress = task.progress();
        if (task.status() == TransferStatus.ZIPPING) {
            progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            percentLabel.setText("...");
        } else {
            progressBar.setProgress(progress);
            percentLabel.setText(Math.round(progress * 100) + "%");
        }

        String sizeText = FormatUtils.formatBytes(task.transferredBytes())
                + " / " + FormatUtils.formatBytes(task.totalBytes());
        if (task.status() == TransferStatus.TRANSFERRING) {
            metricsLabel.setText(sizeText + " • " + FormatUtils.formatSpeed(task.speedBytesPerSec())
                    + " • ETA " + FormatUtils.formatEta(task.etaSeconds()));
        } else if (task.status() == TransferStatus.FAILED && task.errorMessage() != null) {
            metricsLabel.setText(task.errorMessage());
        } else {
            metricsLabel.setText(sizeText);
        }

        updateActionButtons(task.status());
        setGraphic(card);
        setText(null);
    }

    private void applyStatusBadge(FileTransferTask task) {
        statusBadge.getStyleClass().removeAll("online", "offline", "warn", "info");
        switch (task.status()) {
            case COMPLETED -> {
                statusBadge.setText("COMPLETED");
                statusBadge.getStyleClass().add("online");
            }
            case TRANSFERRING, ZIPPING, QUEUED -> {
                statusBadge.setText(task.status().name());
                statusBadge.getStyleClass().add("info");
            }
            case PAUSED -> {
                statusBadge.setText("PAUSED");
                statusBadge.getStyleClass().add("warn");
            }
            case RECOVERING -> {
                statusBadge.setText("RECOVERING #" + Math.max(1, task.retryCount()));
                statusBadge.getStyleClass().add("warn");
            }
            case FAILED, CANCELLED -> {
                statusBadge.setText(task.status().name());
                statusBadge.getStyleClass().add("offline");
            }
        }
    }

    private void updateActionButtons(TransferStatus status) {
        boolean canPause = status == TransferStatus.TRANSFERRING
                || status == TransferStatus.QUEUED
                || status == TransferStatus.ZIPPING;
        boolean canResume = status == TransferStatus.PAUSED || status == TransferStatus.FAILED;
        boolean canCancel = status != TransferStatus.COMPLETED && status != TransferStatus.CANCELLED;

        setButtonVisible(pauseBtn, canPause);
        setButtonVisible(resumeBtn, canResume);
        setButtonVisible(cancelBtn, canCancel);
    }

    private void setButtonVisible(Button btn, boolean visible) {
        btn.setVisible(visible);
        btn.setManaged(visible);
    }
}

