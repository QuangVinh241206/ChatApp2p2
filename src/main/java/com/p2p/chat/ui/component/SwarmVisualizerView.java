package com.p2p.chat.ui.component;

import com.p2p.chat.model.ChunkState;
import com.p2p.chat.model.SwarmChunkSnapshot;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;

import java.util.List;

/**
 * Frontend-owned custom JavaFX component rendering real-time chunk bitmaps
 * and swarm speed metrics for active transfers.
 * TODO [Frontend]: Add per-peer sparkline chart, hover tooltips per chunk, and animated active chunks.
 */
public final class SwarmVisualizerView extends VBox {

    private final Canvas chunkGridCanvas = new Canvas(280, 120);

    public SwarmVisualizerView() {
        getStyleClass().add("swarm-visualizer");
        getChildren().add(chunkGridCanvas);
        renderEmpty();
    }

    public void renderSnapshot(SwarmChunkSnapshot snapshot) {
        if (snapshot == null || snapshot.chunkStates().isEmpty()) {
            renderEmpty();
            return;
        }
        GraphicsContext gc = chunkGridCanvas.getGraphicsContext2D();
        double width = chunkGridCanvas.getWidth();
        double height = chunkGridCanvas.getHeight();
        gc.clearRect(0, 0, width, height);

        List<ChunkState> states = snapshot.chunkStates();
        int count = states.size();
        int cols = 20;
        int rows = Math.max(1, (int) Math.ceil((double) count / cols));
        double gap = 3.0;
        double cellW = Math.max(6.0, (width - (cols + 1) * gap) / cols);
        double cellH = Math.max(6.0, Math.min(14.0, (height - (rows + 1) * gap) / rows));

        for (int i = 0; i < count; i++) {
            int col = i % cols;
            int row = i / cols;
            double x = gap + col * (cellW + gap);
            double y = gap + row * (cellH + gap);
            if (y + cellH > height) {
                break;
            }
            gc.setFill(colorFor(states.get(i)));
            gc.fillRoundRect(x, y, cellW, cellH, 3, 3);
        }
    }

    private void renderEmpty() {
        GraphicsContext gc = chunkGridCanvas.getGraphicsContext2D();
        gc.clearRect(0, 0, chunkGridCanvas.getWidth(), chunkGridCanvas.getHeight());
        gc.setFill(Color.web("#30363d"));
        gc.fillText("No active swarm transfer", 12, 24);
    }

    private Color colorFor(ChunkState state) {
        return switch (state) {
            case COMPLETED -> Color.web("#2ea043");
            case ACTIVE -> Color.web("#58a6ff");
            case FAILED -> Color.web("#f85149");
            case PENDING -> Color.web("#30363d");
        };
    }
}
