package com.p2p.chat.ui.component;

import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.service.HistoryService;
import com.p2p.chat.ui.util.FormatUtils;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Dense enterprise TableView for querying, filtering, opening, and deleting
 * P2P file transfer history records stored in MongoDB.
 */
public final class HistoryPane extends VBox {

    private static final Logger log = LoggerFactory.getLogger(HistoryPane.class);
    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final TextField searchField = new TextField();
    private final ComboBox<String> directionFilter = new ComboBox<>();
    private final ComboBox<String> statusFilter = new ComboBox<>();
    private final Label summaryLabel = new Label("0 records");
    private final TableView<TransferHistoryRecord> tableView = new TableView<>();
    private final ObservableList<TransferHistoryRecord> records = FXCollections.observableArrayList();

    private HistoryService historyService;

    public HistoryPane() {
        setSpacing(14);
        setPadding(new Insets(18));
        VBox.setVgrow(this, Priority.ALWAYS);

        // Top filter toolbar
        HBox toolbar = new HBox(10);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        searchField.setPromptText("Search by file name or peer...");
        searchField.getStyleClass().add("search-field");
        searchField.setPrefWidth(240);
        searchField.textProperty().addListener((obs, o, n) -> refresh());

        directionFilter.getItems().addAll("All Directions", "SEND", "RECEIVE");
        directionFilter.getSelectionModel().selectFirst();
        directionFilter.setOnAction(e -> refresh());

        statusFilter.getItems().addAll("All Statuses", "COMPLETED", "FAILED", "CANCELLED", "PAUSED");
        statusFilter.getSelectionModel().selectFirst();
        statusFilter.setOnAction(e -> refresh());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        summaryLabel.getStyleClass().add("count-badge");

        Button refreshBtn = new Button("Refresh");
        refreshBtn.setGraphic(new FontIcon(Feather.REFRESH_CW));
        refreshBtn.getStyleClass().add("secondary-button");
        refreshBtn.setOnAction(e -> refresh());

        Button clearAllBtn = new Button("Clear All");
        clearAllBtn.setGraphic(new FontIcon(Feather.TRASH_2));
        clearAllBtn.getStyleClass().add("secondary-button");
        clearAllBtn.setOnAction(e -> confirmClearAll());

        toolbar.getChildren().addAll(searchField, directionFilter, statusFilter, spacer, summaryLabel, refreshBtn, clearAllBtn);

        configureTable();
        VBox.setVgrow(tableView, Priority.ALWAYS);

        getChildren().addAll(toolbar, tableView);
    }

    @SuppressWarnings("unchecked")
    private void configureTable() {
        tableView.setItems(records);
        tableView.getStyleClass().add("dense-table");
        tableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        tableView.setPlaceholder(new Label("No transfer history records match your filter."));

        TableColumn<TransferHistoryRecord, String> timeCol = new TableColumn<>("Time");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().startedAt() != null ? DATE_FMT.format(c.getValue().startedAt()) : "--"));
        timeCol.setPrefWidth(125);

        TableColumn<TransferHistoryRecord, String> fileCol = new TableColumn<>("File");
        fileCol.setCellValueFactory(c -> new SimpleStringProperty(
                (c.getValue().zippedFolder() ? "[ZIP] " : "") + c.getValue().fileName()));
        fileCol.setPrefWidth(190);

        TableColumn<TransferHistoryRecord, String> peerCol = new TableColumn<>("Peer / Group");
        peerCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().peerOrGroupName() != null ? c.getValue().peerOrGroupName() : c.getValue().peerOrGroupId()));
        peerCol.setPrefWidth(130);

        TableColumn<TransferHistoryRecord, String> dirCol = new TableColumn<>("Direction");
        dirCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().direction() != null ? c.getValue().direction().name() : "--"));
        dirCol.setPrefWidth(92);
        dirCol.setCellFactory(col -> new TableCell<>() {
            private final Label badge = new Label();
            private final FontIcon icon = new FontIcon(Feather.ARROW_UP_RIGHT);

            {
                badge.setGraphic(icon);
                badge.setGraphicTextGap(5);
                badge.getStyleClass().add("muted-text");
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                icon.setIconCode("RECEIVE".equals(item) ? Feather.ARROW_DOWN_LEFT : Feather.ARROW_UP_RIGHT);
                badge.setText(item);
                setGraphic(badge);
            }
        });

        TableColumn<TransferHistoryRecord, String> sizeCol = new TableColumn<>("Size");
        sizeCol.setCellValueFactory(c -> new SimpleStringProperty(
                FormatUtils.formatBytes(c.getValue().fileSizeBytes())));
        sizeCol.setPrefWidth(85);

        TableColumn<TransferHistoryRecord, String> speedCol = new TableColumn<>("Avg Speed");
        speedCol.setCellValueFactory(c -> new SimpleStringProperty(
                FormatUtils.formatSpeed(c.getValue().averageSpeedBytesPerSec())));
        speedCol.setPrefWidth(95);

        TableColumn<TransferHistoryRecord, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().status() != null ? c.getValue().status().name() : "--"));
        statusCol.setPrefWidth(105);
        statusCol.setCellFactory(col -> new TableCell<>() {
            private final Label pill = new Label();

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                pill.setText(item);
                pill.getStyleClass().setAll("status-pill");
                switch (item) {
                    case "COMPLETED" -> pill.getStyleClass().add("online");
                    case "PAUSED", "RECOVERING" -> pill.getStyleClass().add("warn");
                    case "FAILED", "CANCELLED" -> pill.getStyleClass().add("offline");
                    default -> pill.getStyleClass().add("info");
                }
                setGraphic(pill);
            }
        });

        TableColumn<TransferHistoryRecord, Void> actionsCol = new TableColumn<>("Actions");
        actionsCol.setPrefWidth(90);
        actionsCol.setCellFactory(col -> new TableCell<>() {
            private final Button openBtn = new Button();
            private final Button deleteBtn = new Button();
            private final HBox box = new HBox(4, openBtn, deleteBtn);

            {
                box.setAlignment(Pos.CENTER);
                openBtn.setGraphic(new FontIcon(Feather.FOLDER));
                openBtn.getStyleClass().add("icon-button");
                openBtn.setTooltip(new Tooltip("Open containing folder"));
                openBtn.setOnAction(e -> {
                    TransferHistoryRecord rec = getTableView().getItems().get(getIndex());
                    openContainingFolder(rec.localFilePath());
                });

                deleteBtn.setGraphic(new FontIcon(Feather.TRASH_2));
                deleteBtn.getStyleClass().add("icon-button");
                deleteBtn.setTooltip(new Tooltip("Delete record"));
                deleteBtn.setOnAction(e -> {
                    TransferHistoryRecord rec = getTableView().getItems().get(getIndex());
                    if (historyService != null && rec.id() != null) {
                        historyService.deleteRecord(rec.id()).thenRun(() -> Platform.runLater(HistoryPane.this::refresh));
                    }
                });
            }

            @Override
            protected void updateItem(Void item, boolean empty) {
                super.updateItem(item, empty);
                if (empty) {
                    setGraphic(null);
                } else {
                    TransferHistoryRecord rec = getTableView().getItems().get(getIndex());
                    openBtn.setDisable(rec.localFilePath() == null || rec.localFilePath().isBlank());
                    setGraphic(box);
                }
            }
        });

        tableView.getColumns().addAll(timeCol, fileCol, peerCol, dirCol, sizeCol, speedCol, statusCol, actionsCol);
    }

    public void bindService(HistoryService historyService) {
        this.historyService = historyService;
        refresh();
    }

    public void refresh() {
        if (historyService == null) {
            return;
        }
        String keyword = searchField.getText() == null ? "" : searchField.getText().trim();
        TransferDirection dir = parseDirection(directionFilter.getValue());
        TransferStatus status = parseStatus(statusFilter.getValue());

        historyService.queryHistory(keyword, dir, status, 200).whenComplete((list, err) -> Platform.runLater(() -> {
            if (err != null) {
                log.warn("Failed to query transfer history: {}", err.getMessage());
                return;
            }
            List<TransferHistoryRecord> safe = list == null ? List.of() : list;
            records.setAll(safe);
            summaryLabel.setText(safe.size() == 1 ? "1 record" : safe.size() + " records");
        }));
    }

    private void confirmClearAll() {
        if (historyService == null) {
            return;
        }
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Clear Transfer History");
        alert.setHeaderText("Delete all transfer history records?");
        alert.setContentText("This action removes all persisted history logs from MongoDB.");
        alert.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.OK) {
                historyService.clearAllHistory().thenRun(() -> Platform.runLater(this::refresh));
            }
        });
    }

    private void openContainingFolder(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return;
        }
        Thread.ofVirtual().start(() -> {
            try {
                Path path = Path.of(rawPath);
                Path target = Files.isDirectory(path) ? path : path.getParent();
                if (target != null && Files.exists(target) && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(target.toFile());
                }
            } catch (Exception ex) {
                log.warn("Failed to open folder {}: {}", rawPath, ex.getMessage());
            }
        });
    }

    private TransferDirection parseDirection(String val) {
        if (val == null || val.startsWith("All")) {
            return null;
        }
        try {
            return TransferDirection.valueOf(val);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private TransferStatus parseStatus(String val) {
        if (val == null || val.startsWith("All")) {
            return null;
        }
        try {
            return TransferStatus.valueOf(val);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

