package com.p2p.chat.ui.component;

import com.p2p.chat.model.ChunkState;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.ui.util.FormatUtils;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Frontend-owned custom JavaFX component rendering real-time chunk bitmaps,
 * per-chunk hover tooltips, and per-peer swarm speed bars.
 */
public final class SwarmVisualizerView extends VBox {

    private static final double CANVAS_WIDTH = 280.0;
    private static final double CANVAS_HEIGHT = 112.0;

    private final Label titleLabel = new Label("SWARM VISUALIZER");
    private final Label summaryLabel = new Label("Idle");
    private final Canvas chunkGridCanvas = new Canvas(CANVAS_WIDTH, CANVAS_HEIGHT);
    private final Tooltip chunkTooltip = new Tooltip();
    private final VBox perPeerSpeedBox = new VBox(5);

    private SwarmChunkSnapshot lastSnapshot;
    private boolean darkTheme = true;
    private int hoveredChunkIndex = -1;

    // Cached grid layout for accurate hover hit-testing
    private int gridCols = 20;
    private double gridGap = 3.0;
    private double gridCellW = 10.0;
    private double gridCellH = 10.0;
    private int renderedChunkCount = 0;

    public SwarmVisualizerView() {
        setSpacing(8);
        getStyleClass().add("swarm-visualizer");

        HBox header = new HBox(8);
        header.setAlignment(Pos.CENTER_LEFT);
        titleLabel.getStyleClass().add("section-header");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        summaryLabel.getStyleClass().add("muted-text");
        header.getChildren().addAll(titleLabel, spacer, summaryLabel);

        HBox legend = buildLegend();

        perPeerSpeedBox.setVisible(false);
        perPeerSpeedBox.setManaged(false);

        setupCanvasHoverTooltip();

        getChildren().addAll(header, legend, chunkGridCanvas, perPeerSpeedBox);
        renderEmpty();
    }

    private HBox buildLegend() {
        HBox legend = new HBox(10);
        legend.setAlignment(Pos.CENTER_LEFT);
        legend.getChildren().addAll(
                legendItem("Done", Color.web("#22C55E")),
                legendItem("Active", Color.web("#2563EB")),
                legendItem("Fail", Color.web("#EF4444")),
                legendItem("Wait", Color.web("#475569"))
        );
        return legend;
    }

    private HBox legendItem(String text, Color color) {
        HBox item = new HBox(4);
        item.setAlignment(Pos.CENTER_LEFT);
        Rectangle swatch = new Rectangle(8, 8, color);
        swatch.setArcWidth(2);
        swatch.setArcHeight(2);
        Label lbl = new Label(text);
        lbl.setStyle("-fx-font-size: 10px;");
        lbl.getStyleClass().add("muted-text");
        item.getChildren().addAll(swatch, lbl);
        return item;
    }

    private void setupCanvasHoverTooltip() {
        Tooltip.install(chunkGridCanvas, chunkTooltip);
        chunkGridCanvas.setOnMouseMoved(event -> {
            int idx = hitTestChunk(event.getX(), event.getY());
            if (idx != hoveredChunkIndex) {
                hoveredChunkIndex = idx;
                if (idx >= 0 && lastSnapshot != null && idx < lastSnapshot.chunkStates().size()) {
                    ChunkState state = lastSnapshot.chunkStates().get(idx);
                    chunkTooltip.setText(String.format("Chunk #%d / %d — %s",
                            idx + 1, lastSnapshot.totalChunks(), state.name()));
                } else {
                    chunkTooltip.setText("Chunk grid");
                }
                if (lastSnapshot != null) {
                    drawChunkGrid(lastSnapshot);
                }
            }
        });
        chunkGridCanvas.setOnMouseExited(event -> {
            if (hoveredChunkIndex != -1) {
                hoveredChunkIndex = -1;
                if (lastSnapshot != null) {
                    drawChunkGrid(lastSnapshot);
                }
            }
        });
    }

    private int hitTestChunk(double mx, double my) {
        if (lastSnapshot == null || renderedChunkCount == 0) {
            return -1;
        }
        int col = (int) ((mx - gridGap) / (gridCellW + gridGap));
        int row = (int) ((my - gridGap) / (gridCellH + gridGap));
        if (col < 0 || col >= gridCols || row < 0) {
            return -1;
        }
        double cellX = gridGap + col * (gridCellW + gridGap);
        double cellY = gridGap + row * (gridCellH + gridGap);
        if (mx < cellX || mx > cellX + gridCellW || my < cellY || my > cellY + gridCellH) {
            return -1;
        }
        int idx = row * gridCols + col;
        return idx < renderedChunkCount ? idx : -1;
    }

    public void setDarkTheme(boolean darkTheme) {
        this.darkTheme = darkTheme;
        if (lastSnapshot != null && !lastSnapshot.chunkStates().isEmpty()) {
            drawChunkGrid(lastSnapshot);
        } else {
            renderEmpty();
        }
    }

    public void renderSnapshot(SwarmChunkSnapshot snapshot) {
        this.lastSnapshot = snapshot;
        if (snapshot == null || snapshot.chunkStates().isEmpty()) {
            renderEmpty();
            return;
        }

        summaryLabel.setText(String.format("%d/%d • %s • ETA %s",
                snapshot.completedChunks(),
                snapshot.totalChunks(),
                FormatUtils.formatSpeed(snapshot.totalSpeedBytesPerSec()),
                FormatUtils.formatEta(snapshot.etaSeconds())));

        drawChunkGrid(snapshot);
        renderPerPeerSpeeds(snapshot.perPeerSpeedBytesPerSec());
    }

    private void drawChunkGrid(SwarmChunkSnapshot snapshot) {
        GraphicsContext gc = chunkGridCanvas.getGraphicsContext2D();
        double width = chunkGridCanvas.getWidth();
        double height = chunkGridCanvas.getHeight();
        gc.clearRect(0, 0, width, height);

        List<ChunkState> states = snapshot.chunkStates();
        int count = states.size();
        gridCols = count <= 40 ? 12 : (count <= 120 ? 18 : 24);
        int rows = Math.max(1, (int) Math.ceil((double) count / gridCols));
        gridGap = 2.5;
        gridCellW = Math.max(5.0, (width - (gridCols + 1) * gridGap) / gridCols);
        gridCellH = Math.max(5.0, Math.min(13.0, (height - (rows + 1) * gridGap) / rows));

        renderedChunkCount = 0;
        for (int i = 0; i < count; i++) {
            int col = i % gridCols;
            int row = i / gridCols;
            double x = gridGap + col * (gridCellW + gridGap);
            double y = gridGap + row * (gridCellH + gridGap);
            if (y + gridCellH > height) {
                break;
            }
            renderedChunkCount = i + 1;
            gc.setFill(colorFor(states.get(i)));
            gc.fillRoundRect(x, y, gridCellW, gridCellH, 2.5, 2.5);

            if (i == hoveredChunkIndex) {
                gc.setStroke(darkTheme ? Color.WHITE : Color.web("#0F172A"));
                gc.setLineWidth(1.5);
                gc.strokeRoundRect(x, y, gridCellW, gridCellH, 2.5, 2.5);
            }
        }
    }

    private void renderPerPeerSpeeds(Map<String, Double> peerSpeeds) {
        perPeerSpeedBox.getChildren().clear();
        if (peerSpeeds == null || peerSpeeds.isEmpty()) {
            perPeerSpeedBox.setVisible(false);
            perPeerSpeedBox.setManaged(false);
            return;
        }

        perPeerSpeedBox.setVisible(true);
        perPeerSpeedBox.setManaged(true);

        Label header = new Label("PEER STREAMS");
        header.setStyle("-fx-font-size: 10px; -fx-font-weight: bold;");
        header.getStyleClass().add("muted-text");
        perPeerSpeedBox.getChildren().add(header);

        double maxSpeed = peerSpeeds.values().stream()
                .mapToDouble(Double::doubleValue)
                .max()
                .orElse(1.0);
        if (maxSpeed <= 0) {
            maxSpeed = 1.0;
        }

        final double denom = maxSpeed;
        peerSpeeds.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .limit(4)
                .forEach(entry -> {
                    HBox row = new HBox(6);
                    row.setAlignment(Pos.CENTER_LEFT);

                    Label peerLbl = new Label(entry.getKey());
                    peerLbl.setMinWidth(68);
                    peerLbl.setMaxWidth(68);
                    peerLbl.setStyle("-fx-font-size: 11px;");
                    peerLbl.getStyleClass().add("muted-text");

                    ProgressBar bar = new ProgressBar(Math.min(1.0, Math.max(0.05, entry.getValue() / denom)));
                    bar.setMaxWidth(Double.MAX_VALUE);
                    bar.setPrefHeight(7);
                    bar.getStyleClass().add("transfer-progress");
                    HBox.setHgrow(bar, Priority.ALWAYS);

                    Label speedLbl = new Label(FormatUtils.formatSpeed(entry.getValue()));
                    speedLbl.setMinWidth(62);
                    speedLbl.setAlignment(Pos.CENTER_RIGHT);
                    speedLbl.setStyle("-fx-font-size: 11px;");
                    speedLbl.getStyleClass().add("primary-text");

                    row.getChildren().addAll(peerLbl, bar, speedLbl);
                    perPeerSpeedBox.getChildren().add(row);
                });
    }

    private void renderEmpty() {
        summaryLabel.setText("Idle");
        renderedChunkCount = 0;
        perPeerSpeedBox.getChildren().clear();
        perPeerSpeedBox.setVisible(false);
        perPeerSpeedBox.setManaged(false);

        GraphicsContext gc = chunkGridCanvas.getGraphicsContext2D();
        gc.clearRect(0, 0, chunkGridCanvas.getWidth(), chunkGridCanvas.getHeight());
        gc.setFill(darkTheme ? Color.web("#64748B") : Color.web("#94A3B8"));
        gc.setFont(Font.font("Inter", 12));
        gc.fillText("Select or start a transfer to inspect chunks", 12, 26);
    }

    private Color colorFor(ChunkState state) {
        return switch (state) {
            case COMPLETED -> Color.web("#22C55E");
            case ACTIVE -> Color.web("#2563EB");
            case FAILED -> Color.web("#EF4444");
            case PENDING -> darkTheme ? Color.web("#334155") : Color.web("#CBD5E1");
        };
    }
}
