package com.p2p.chat.ui.component;

import com.p2p.chat.model.PeerInfo;
import javafx.animation.AnimationTimer;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.util.List;
import java.util.function.Consumer;

/**
 * Local Radar view combining an animated circular LAN sweep Canvas
 * with a live list of discovered peers, RTT latency badges, Scan, and Manual Connect actions.
 */
public final class LocalRadarPane extends VBox {

    private static final double CANVAS_SIZE = 320.0;

    private final Canvas radarCanvas = new Canvas(CANVAS_SIZE, CANVAS_SIZE);
    private final ListView<PeerInfo> lanPeerListView = new ListView<>();
    private final Label peerCountBadge = new Label("0 peers");
    private final Label scanStatusLabel = new Label("UDP Broadcast Radar Ready");
    private final Button scanButton = new Button("Scan Network");
    private final Button manualConnectButton = new Button("Manual Connect");

    private ObservableList<PeerInfo> peers;
    private Consumer<PeerInfo> onOpenChat;
    private Runnable onScanRequested;
    private Runnable onManualConnectRequested;

    private boolean darkTheme = true;
    private double sweepAngleDeg = 0.0;
    private long lastFrameNanos = 0L;
    private boolean scanningPulse = false;
    private String localDisplayName = "You";
    private String hoveredPeerId = null;
    private final Tooltip radarTooltip = new Tooltip();

    private final AnimationTimer radarTimer = new AnimationTimer() {
        @Override
        public void handle(long now) {
            if (lastFrameNanos == 0L) {
                lastFrameNanos = now;
                return;
            }
            double deltaSec = (now - lastFrameNanos) / 1_000_000_000.0;
            lastFrameNanos = now;

            double speedDegPerSec = scanningPulse ? 160.0 : 75.0;
            sweepAngleDeg = (sweepAngleDeg + deltaSec * speedDegPerSec) % 360.0;
            drawRadar();
        }
    };

    public LocalRadarPane() {
        setSpacing(16);
        setPadding(new Insets(18));
        VBox.setVgrow(this, Priority.ALWAYS);

        // Top Header Toolbar
        HBox toolbar = new HBox(10);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        FontIcon radarIcon = new FontIcon(Feather.RADIO);
        radarIcon.setIconSize(18);
        Label title = new Label("Local Radar — LAN Peer Discovery");
        title.getStyleClass().add("chat-title");

        peerCountBadge.getStyleClass().add("count-badge");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        scanButton.setGraphic(new FontIcon(Feather.REFRESH_CW));
        scanButton.getStyleClass().add("primary-button");
        scanButton.setOnAction(e -> {
            if (onScanRequested != null) {
                onScanRequested.run();
            }
        });

        manualConnectButton.setGraphic(new FontIcon(Feather.LINK_2));
        manualConnectButton.getStyleClass().add("secondary-button");
        manualConnectButton.setOnAction(e -> {
            if (onManualConnectRequested != null) {
                onManualConnectRequested.run();
            }
        });

        toolbar.getChildren().addAll(radarIcon, title, peerCountBadge, spacer, manualConnectButton, scanButton);

        setupCanvasInteraction();

        // Main Split Content: Left Radar Canvas Card | Right LAN Device List Card
        HBox splitBody = new HBox(16);
        VBox.setVgrow(splitBody, Priority.ALWAYS);

        VBox radarCard = new VBox(12);
        radarCard.setAlignment(Pos.CENTER);
        radarCard.getStyleClass().add("radar-canvas-card");
        radarCard.setMinWidth(356);
        radarCard.setPrefWidth(368);

        StackPane canvasWrapper = new StackPane(radarCanvas);
        canvasWrapper.setAlignment(Pos.CENTER);

        scanStatusLabel.getStyleClass().add("muted-text");
        Label hintLabel = new Label("Distance from center reflects RTT latency (ms)");
        hintLabel.getStyleClass().add("muted-text");

        radarCard.getChildren().addAll(canvasWrapper, scanStatusLabel, hintLabel);

        VBox listCard = new VBox(10);
        listCard.getStyleClass().add("card-panel");
        HBox.setHgrow(listCard, Priority.ALWAYS);

        HBox listHeader = new HBox(8);
        listHeader.setAlignment(Pos.CENTER_LEFT);
        Label listTitle = new Label("DISCOVERED DEVICES ON LAN");
        listTitle.getStyleClass().add("section-header");
        listHeader.getChildren().add(listTitle);

        configurePeerListView();
        VBox.setVgrow(lanPeerListView, Priority.ALWAYS);

        Label emptyState = new Label("No LAN peers discovered yet.\nClick 'Scan Network' or use 'Manual Connect' (IP:Port) for localhost testing.");
        emptyState.getStyleClass().add("muted-text");
        emptyState.setWrapText(true);
        emptyState.setTextAlignment(TextAlignment.CENTER);
        lanPeerListView.setPlaceholder(emptyState);

        listCard.getChildren().addAll(listHeader, lanPeerListView);
        splitBody.getChildren().addAll(radarCard, listCard);

        getChildren().addAll(toolbar, splitBody);
        drawRadar();
    }

    private void configurePeerListView() {
        lanPeerListView.getStyleClass().add("sidebar-list");
        lanPeerListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(PeerInfo peer, boolean empty) {
                super.updateItem(peer, empty);
                if (empty || peer == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }

                HBox card = new HBox(12);
                card.setAlignment(Pos.CENTER_LEFT);
                card.getStyleClass().add("radar-peer-card");

                StackPane avatar = new StackPane();
                avatar.getStyleClass().add("avatar-circle");
                String initial = peer.displayName().isBlank()
                        ? "P"
                        : peer.displayName().substring(0, 1).toUpperCase();
                Label initialLbl = new Label(initial);
                initialLbl.getStyleClass().add("avatar-circle-label");
                avatar.getChildren().add(initialLbl);

                VBox info = new VBox(3);
                HBox.setHgrow(info, Priority.ALWAYS);

                HBox nameRow = new HBox(8);
                nameRow.setAlignment(Pos.CENTER_LEFT);
                Label nameLbl = new Label(peer.displayName());
                nameLbl.getStyleClass().add("primary-text");

                Label statusLbl = new Label(peer.status().name());
                statusLbl.getStyleClass().addAll("status-pill",
                        peer.status() == PeerInfo.PeerStatus.ONLINE ? "online" : "warn");
                nameRow.getChildren().addAll(nameLbl, statusLbl);

                String endpoint = String.format("%s:%d (File: %d)",
                        peer.ipAddress(), peer.controlPort(), peer.transferPort());
                Label endpointLbl = new Label(endpoint);
                endpointLbl.getStyleClass().add("muted-text");
                info.getChildren().addAll(nameRow, endpointLbl);

                long rtt = peer.rttLatencyMs();
                Label latencyBadge = new Label(rtt < 0 ? "—" : (rtt + " ms"));
                latencyBadge.getStyleClass().add("latency-pill");
                if (rtt >= 0) {
                    if (rtt < 30) {
                        latencyBadge.getStyleClass().add("latency-good");
                    } else if (rtt < 100) {
                        latencyBadge.getStyleClass().add("latency-medium");
                    } else {
                        latencyBadge.getStyleClass().add("latency-high");
                    }
                }

                Button chatBtn = new Button("Chat");
                chatBtn.setGraphic(new FontIcon(Feather.MESSAGE_SQUARE));
                chatBtn.getStyleClass().add("primary-button");
                chatBtn.setOnAction(e -> {
                    if (onOpenChat != null) {
                        onOpenChat.accept(peer);
                    }
                });

                card.getChildren().addAll(avatar, info, latencyBadge, chatBtn);
                setGraphic(card);
                setText(null);
            }
        });
    }

    public void bindPeers(ObservableList<PeerInfo> peers) {
        this.peers = peers;
        lanPeerListView.setItems(peers);
        updatePeerCount();
        peers.addListener((ListChangeListener<PeerInfo>) c -> {
            updatePeerCount();
            drawRadar();
        });
    }

    public void setLocalDisplayName(String localDisplayName) {
        if (localDisplayName != null && !localDisplayName.isBlank()) {
            this.localDisplayName = localDisplayName;
        }
    }

    public void setOnOpenChat(Consumer<PeerInfo> onOpenChat) {
        this.onOpenChat = onOpenChat;
    }

    public void setOnScanRequested(Runnable onScanRequested) {
        this.onScanRequested = onScanRequested;
    }

    public void setOnManualConnectRequested(Runnable onManualConnectRequested) {
        this.onManualConnectRequested = onManualConnectRequested;
    }

    public void setScanning(boolean scanning) {
        this.scanningPulse = scanning;
        scanButton.setDisable(scanning);
        scanButton.setText(scanning ? "Scanning..." : "Scan Network");
        scanStatusLabel.setText(scanning ? "Broadcasting DISCOVER_PING on LAN..." : "UDP Broadcast Radar Ready");
    }

    public void setDarkTheme(boolean darkTheme) {
        this.darkTheme = darkTheme;
        drawRadar();
    }

    public void startAnimation() {
        lastFrameNanos = 0L;
        radarTimer.start();
    }

    public void stopAnimation() {
        radarTimer.stop();
    }

    private void updatePeerCount() {
        int count = peers == null ? 0 : peers.size();
        peerCountBadge.setText(count == 1 ? "1 peer" : count + " peers");
    }

    private void drawRadar() {
        GraphicsContext gc = radarCanvas.getGraphicsContext2D();
        double w = radarCanvas.getWidth();
        double h = radarCanvas.getHeight();
        double cx = w / 2.0;
        double cy = h / 2.0;
        double maxRadius = Math.min(w, h) / 2.0 - 16.0;

        gc.clearRect(0, 0, w, h);

        Color bgColor = darkTheme ? Color.web("#0B1220") : Color.web("#F1F5F9");
        Color ringColor = darkTheme ? Color.web("#1E293B") : Color.web("#CBD5E1");
        Color outerRingColor = darkTheme ? Color.web("#334155") : Color.web("#94A3B8");
        Color textColor = darkTheme ? Color.web("#CBD5E1") : Color.web("#334155");
        Color primary = Color.web("#2563EB");
        Color sweepColor = Color.rgb(37, 99, 235, darkTheme ? 0.24 : 0.18);
        Color sweepEdge = Color.rgb(59, 130, 246, 0.85);

        // Radar disc background
        gc.setFill(bgColor);
        gc.fillOval(cx - maxRadius, cy - maxRadius, maxRadius * 2, maxRadius * 2);

        // Concentric rings
        gc.setLineWidth(1.0);
        for (int i = 1; i <= 3; i++) {
            double r = maxRadius * (i / 3.0);
            gc.setStroke(i == 3 ? outerRingColor : ringColor);
            gc.strokeOval(cx - r, cy - r, r * 2, r * 2);
        }

        // Crosshair axes
        gc.setStroke(ringColor);
        gc.strokeLine(cx - maxRadius, cy, cx + maxRadius, cy);
        gc.strokeLine(cx, cy - maxRadius, cx, cy + maxRadius);

        // Sweeping sector (60 degrees wedge)
        gc.setFill(sweepColor);
        gc.fillArc(cx - maxRadius, cy - maxRadius, maxRadius * 2, maxRadius * 2,
                sweepAngleDeg, 60.0, ArcType.ROUND);

        // Leading sweep line
        double rad = Math.toRadians(-sweepAngleDeg);
        gc.setStroke(sweepEdge);
        gc.setLineWidth(2.0);
        gc.strokeLine(cx, cy, cx + Math.cos(rad) * maxRadius, cy + Math.sin(rad) * maxRadius);

        // Center local node
        gc.setFill(primary);
        gc.fillOval(cx - 6, cy - 6, 12, 12);
        gc.setStroke(Color.WHITE);
        gc.setLineWidth(1.5);
        gc.strokeOval(cx - 6, cy - 6, 12, 12);

        gc.setFill(textColor);
        gc.setFont(Font.font("Inter", FontWeight.BOLD, 11));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText(localDisplayName, cx, cy + 19);

        // Discovered peer blips
        List<PeerInfo> snapshot = peers == null ? List.of() : List.copyOf(peers);
        for (PeerInfo peer : snapshot) {
            double[] pos = computeBlipPosition(peer, cx, cy, maxRadius);
            double px = pos[0];
            double py = pos[1];
            boolean isHovered = peer.peerId().equals(hoveredPeerId);

            Color blipColor = peer.rttLatencyMs() < 0
                    ? Color.web("#38BDF8")
                    : (peer.rttLatencyMs() < 30
                    ? Color.web("#22C55E")
                    : (peer.rttLatencyMs() < 100 ? Color.web("#F59E0B") : Color.web("#EF4444")));

            gc.setFill(Color.rgb(
                    (int) (blipColor.getRed() * 255),
                    (int) (blipColor.getGreen() * 255),
                    (int) (blipColor.getBlue() * 255),
                    isHovered ? 0.42 : 0.25));
            double haloR = isHovered ? 14 : 11;
            gc.fillOval(px - haloR, py - haloR, haloR * 2, haloR * 2);

            gc.setFill(blipColor);
            gc.fillOval(px - 5, py - 5, 10, 10);

            if (isHovered) {
                gc.setStroke(darkTheme ? Color.WHITE : Color.web("#0F172A"));
                gc.setLineWidth(1.5);
                gc.strokeOval(px - 7, py - 7, 14, 14);
            }

            gc.setFill(textColor);
            gc.setFont(Font.font("Inter", FontWeight.SEMI_BOLD, 11));
            String rttLabel = peer.rttLatencyMs() < 0 ? "—" : (peer.rttLatencyMs() + "ms");
            gc.fillText(peer.displayName() + " (" + rttLabel + ")", px, py - 12);
        }
    }

    private void setupCanvasInteraction() {
        Tooltip.install(radarCanvas, radarTooltip);
        radarCanvas.setOnMouseMoved(e -> {
            PeerInfo hit = findBlipAt(e.getX(), e.getY());
            hoveredPeerId = hit != null ? hit.peerId() : null;
            radarCanvas.setCursor(hit != null ? javafx.scene.Cursor.HAND : javafx.scene.Cursor.DEFAULT);
            if (hit != null) {
                String rttLabel = hit.rttLatencyMs() < 0 ? "—" : (hit.rttLatencyMs() + " ms");
                radarTooltip.setText(String.format("%s (%s:%d) • %s — Click to chat",
                        hit.displayName(), hit.ipAddress(), hit.controlPort(), rttLabel));
            } else {
                radarTooltip.setText("Local Radar");
            }
        });
        radarCanvas.setOnMouseClicked(e -> {
            PeerInfo hit = findBlipAt(e.getX(), e.getY());
            if (hit != null && onOpenChat != null) {
                onOpenChat.accept(hit);
            }
        });
        radarCanvas.setOnMouseExited(e -> {
            hoveredPeerId = null;
            radarCanvas.setCursor(javafx.scene.Cursor.DEFAULT);
        });
    }

    private PeerInfo findBlipAt(double mx, double my) {
        if (peers == null || peers.isEmpty()) {
            return null;
        }
        double cx = radarCanvas.getWidth() / 2.0;
        double cy = radarCanvas.getHeight() / 2.0;
        double maxRadius = Math.min(radarCanvas.getWidth(), radarCanvas.getHeight()) / 2.0 - 16.0;
        for (PeerInfo peer : List.copyOf(peers)) {
            double[] pos = computeBlipPosition(peer, cx, cy, maxRadius);
            double dx = mx - pos[0];
            double dy = my - pos[1];
            if (dx * dx + dy * dy <= 16.0 * 16.0) {
                return peer;
            }
        }
        return null;
    }

    private double[] computeBlipPosition(PeerInfo peer, double cx, double cy, double maxRadius) {
        double angleRad = ((peer.peerId().hashCode() & 0xFFFF) % 360) * Math.PI / 180.0;
        double normalizedRtt = Math.min(1.0, Math.max(0.22, peer.rttLatencyMs() / 150.0));
        double r = maxRadius * normalizedRtt * 0.88;
        return new double[]{cx + Math.cos(angleRad) * r, cy + Math.sin(angleRad) * r};
    }
}

