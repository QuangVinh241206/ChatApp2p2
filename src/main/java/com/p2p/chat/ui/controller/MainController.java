package com.p2p.chat.ui.controller;

import com.p2p.chat.ServiceRegistry;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.ui.component.ChatBubbleCell;
import com.p2p.chat.ui.component.FolderZipConfirmDialog;
import com.p2p.chat.ui.component.GroupDialog;
import com.p2p.chat.ui.component.HistoryPane;
import com.p2p.chat.ui.component.LiveMediaPreviewPane;
import com.p2p.chat.ui.component.LocalRadarPane;
import com.p2p.chat.ui.component.ManualConnectDialog;
import com.p2p.chat.ui.component.MessengerIconFactory;
import com.p2p.chat.ui.component.MessengerIconPicker;
import com.p2p.chat.ui.component.SettingsPane;
import com.p2p.chat.ui.component.SwarmVisualizerView;
import com.p2p.chat.ui.component.TransferCardCell;
import com.p2p.chat.ui.theme.ThemeManager;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Frontend-owned main shell controller.
 * Communicates with Backend strictly through {@link ServiceRegistry} interfaces and {@link com.p2p.chat.event.AppEventBus}.
 */
public final class MainController {

    private static final Logger log = LoggerFactory.getLogger(MainController.class);

    private enum NavSection {
        CHAT,
        RADAR,
        HISTORY,
        SETTINGS
    }

    @FXML
    private BorderPane rootPane;
    @FXML
    private Button navChatBtn;
    @FXML
    private Button navRadarBtn;
    @FXML
    private Button navHistoryBtn;
    @FXML
    private Button navSettingsBtn;
    @FXML
    private FontIcon themeToggleIcon;

    @FXML
    private Label localPeerAvatarLabel;
    @FXML
    private Label localPeerNameLabel;
    @FXML
    private Label localPeerAddressLabel;
    @FXML
    private TextField sidebarSearchField;
    @FXML
    private Label peerCountBadge;
    @FXML
    private Label groupCountBadge;

    @FXML
    private Label nodeStatusBadge;
    @FXML
    private Label mongoStatusBadge;
    @FXML
    private Label activeChatTitle;
    @FXML
    private Label activeChatSubtitle;

    @FXML
    private ListView<PeerInfo> peerListView;
    @FXML
    private ListView<GroupRoom> groupListView;
    @FXML
    private ListView<ChatMessage> chatListView;
    @FXML
    private ListView<FileTransferTask> transferListView;

    @FXML
    private TextField messageInput;
    @FXML
    private StackPane chatDropContainer;
    @FXML
    private StackPane dropOverlay;
    @FXML
    private VBox radarContainer;
    @FXML
    private VBox historyContainer;
    @FXML
    private VBox settingsContainer;
    @FXML
    private VBox inspectorContainer;
    @FXML
    private Button manageGroupBtn;
    @FXML
    private Button recordVoiceButton;
    @FXML
    private Button emojiPickerButton;
    @FXML
    private Button quickLikeButton;
    @FXML
    private HBox voiceRecordingBar;
    @FXML
    private Circle recordingDot;
    @FXML
    private HBox voiceWaveBox;
    @FXML
    private Label voiceTimerLabel;

    private final ObservableList<PeerInfo> peers = FXCollections.observableArrayList();
    private final FilteredList<PeerInfo> filteredPeers = new FilteredList<>(peers, p -> true);

    private final ObservableList<GroupRoom> groups = FXCollections.observableArrayList();
    private final FilteredList<GroupRoom> filteredGroups = new FilteredList<>(groups, g -> true);

    private final ObservableList<ChatMessage> messages = FXCollections.observableArrayList();
    private final ObservableList<FileTransferTask> transfers = FXCollections.observableArrayList();

    private final ThemeManager themeManager = new ThemeManager();
    private final LocalRadarPane localRadarPane = new LocalRadarPane();
    private final HistoryPane historyPane = new HistoryPane();
    private final SettingsPane settingsPane = new SettingsPane();
    private final SwarmVisualizerView swarmVisualizer = new SwarmVisualizerView();
    private final LiveMediaPreviewPane mediaPreviewPane = new LiveMediaPreviewPane();

    private final Map<String, Integer> unreadCounts = new HashMap<>();
    private ServiceRegistry services;
    private String activeConversationId = "local-sandbox";
    private boolean activeIsGroup = false;
    private boolean inspectorVisible = true;
    private Timeline voiceTimerTimeline;
    private Timeline voiceWaveTimeline;
    private int voiceElapsedSeconds = 0;
    private MessengerIconPicker iconPicker;

    @FXML
    public void initialize() {
        setupTheme();
        setupSidebarLists();
        setupChatAndTransferLists();
        setupLocalRadar();
        setupMessengerIcons();
        historyContainer.getChildren().setAll(historyPane);
        settingsContainer.getChildren().setAll(settingsPane);

        inspectorContainer.getChildren().addAll(swarmVisualizer, mediaPreviewPane);
        setupDragAndDrop();
        switchSection(NavSection.CHAT);
    }

    private void setupTheme() {
        themeManager.setOnThemeChanged(mode -> {
            boolean isDark = mode == ThemeManager.ThemeMode.DARK;
            themeToggleIcon.setIconCode(isDark ? Feather.SUN : Feather.MOON);
            localRadarPane.setDarkTheme(isDark);
            swarmVisualizer.setDarkTheme(isDark);
            settingsPane.syncThemeSelection(mode);
        });
        themeManager.attachRoot(rootPane);
    }

    private void setupSidebarLists() {
        peerListView.setItems(filteredPeers);
        peerListView.setPlaceholder(createSidebarPlaceholder("No peers online"));
        peerListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(PeerInfo item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                setGraphic(buildPeerRow(item));
                setText(null);
            }
        });
        peerListView.getSelectionModel().selectedItemProperty().addListener((obs, oldPeer, newPeer) -> {
            if (newPeer != null) {
                groupListView.getSelectionModel().clearSelection();
                openPeerChat(newPeer);
            }
        });

        groupListView.setItems(filteredGroups);
        groupListView.setPlaceholder(createSidebarPlaceholder("No groups joined"));
        groupListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(GroupRoom item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                setGraphic(buildGroupRow(item));
                setText(null);
            }
        });
        groupListView.getSelectionModel().selectedItemProperty().addListener((obs, oldGroup, newGroup) -> {
            if (newGroup != null) {
                peerListView.getSelectionModel().clearSelection();
                openGroupChat(newGroup);
            }
        });

        sidebarSearchField.textProperty().addListener((obs, oldVal, query) -> applySidebarFilter(query));
    }

    private void setupChatAndTransferLists() {
        chatListView.setItems(messages);
        chatListView.setPlaceholder(createSidebarPlaceholder("Send a message or drop files / folders here to start P2P transfer"));
        chatListView.setCellFactory(ignored -> new ChatBubbleCell(
                () -> services != null ? services.getP2pNodeService().getLocalPeer().peerId() : null,
                path -> {
                    ensureInspectorVisible();
                    mediaPreviewPane.previewFile(path);
                },
                this::openPathInDesktop
        ));

        transferListView.setItems(transfers);
        transferListView.setPlaceholder(createSidebarPlaceholder("No active transfers"));
        transferListView.setCellFactory(ignored -> new TransferCardCell(
                id -> {
                    if (services != null) {
                        services.getFileTransferService().pauseTransfer(id);
                    }
                },
                id -> {
                    if (services != null) {
                        services.getFileTransferService().resumeTransfer(id);
                    }
                },
                id -> {
                    if (services != null) {
                        services.getFileTransferService().cancelTransfer(id);
                    }
                }
        ));
        transferListView.getSelectionModel().selectedItemProperty().addListener((obs, oldTask, newTask) -> {
            if (newTask != null && services != null) {
                services.getFileTransferService().getSwarmSnapshot(newTask.transferId())
                        .ifPresent(swarmVisualizer::renderSnapshot);
            }
        });
    }

    private void setupMessengerIcons() {
        if (emojiPickerButton != null) {
            emojiPickerButton.setGraphic(MessengerIconFactory.createIcon("😂", 18));
        }
        if (quickLikeButton != null) {
            quickLikeButton.setGraphic(MessengerIconFactory.createIcon("👍", 18));
        }
        iconPicker = new MessengerIconPicker(
                token -> {
                    int caret = messageInput.getCaretPosition();
                    String cur = messageInput.getText() == null ? "" : messageInput.getText();
                    String next = cur.substring(0, caret) + token + cur.substring(caret);
                    messageInput.setText(next);
                    messageInput.positionCaret(caret + token.length());
                    messageInput.requestFocus();
                },
                token -> {
                    if (services != null) {
                        services.getChatService().sendText(activeConversationId, activeIsGroup, token);
                    }
                }
        );
    }

    private void setupLocalRadar() {
        localRadarPane.bindPeers(peers);
        localRadarPane.setOnScanRequested(this::onScanRadar);
        localRadarPane.setOnManualConnectRequested(this::onOpenManualConnect);
        localRadarPane.setOnOpenChat(peer -> {
            peerListView.getSelectionModel().select(peer);
            openPeerChat(peer);
            switchSection(NavSection.CHAT);
        });
        radarContainer.getChildren().setAll(localRadarPane);
    }

    public void initServices(ServiceRegistry services) {
        this.services = services;
        PeerInfo local = services.getP2pNodeService().getLocalPeer();

        String initial = local.displayName().isBlank()
                ? "P"
                : local.displayName().substring(0, 1).toUpperCase(Locale.ROOT);
        localPeerAvatarLabel.setText(initial);
        localPeerNameLabel.setText(local.displayName());
        localPeerAddressLabel.setText(local.ipAddress() + ":" + local.controlPort());
        localRadarPane.setLocalDisplayName(local.displayName());
        historyPane.bindService(services.getHistoryService());
        settingsPane.bind(services.getConfig(), themeManager);

        var bus = services.getEventBus();
        bus.subscribe(AppEvent.NodeStatusEvent.class, e -> Platform.runLater(() -> updateStatusPills(e)));

        bus.subscribe(AppEvent.PeerDiscoveredEvent.class, e -> Platform.runLater(() -> upsertPeer(e.peer())));

        bus.subscribe(AppEvent.PeerLostEvent.class, e -> Platform.runLater(() -> {
            peers.removeIf(p -> p.peerId().equals(e.peerId()));
            peerCountBadge.setText(String.valueOf(peers.size()));
        }));

        bus.subscribe(AppEvent.GroupUpdatedEvent.class, e -> Platform.runLater(() -> upsertGroup(e.group())));

        bus.subscribe(AppEvent.MessageReceivedEvent.class, e -> Platform.runLater(() -> {
            ChatMessage msg = e.message();
            if (msg.conversationId().equals(activeConversationId)) {
                messages.add(msg);
                chatListView.scrollTo(messages.size() - 1);
                if (msg.attachmentPath() != null) {
                    mediaPreviewPane.previewFile(Path.of(msg.attachmentPath()));
                }
            } else {
                unreadCounts.merge(msg.conversationId(), 1, Integer::sum);
                peerListView.refresh();
                groupListView.refresh();
            }
        }));

        bus.subscribe(AppEvent.TransferUpdatedEvent.class, e -> Platform.runLater(() -> {
            FileTransferTask task = e.task();
            upsertTransfer(task);

            FileTransferTask selected = transferListView.getSelectionModel().getSelectedItem();
            if (selected == null || selected.transferId().equals(task.transferId())) {
                services.getFileTransferService().getSwarmSnapshot(task.transferId())
                        .ifPresent(swarmVisualizer::renderSnapshot);
            }

            if (task.status() == com.p2p.chat.model.TransferStatus.COMPLETED
                    || task.status() == com.p2p.chat.model.TransferStatus.FAILED
                    || task.status() == com.p2p.chat.model.TransferStatus.CANCELLED) {
                historyPane.refresh();
            }
        }));

        bus.subscribe(AppEvent.SwarmSnapshotEvent.class, e -> Platform.runLater(() -> {
            FileTransferTask selected = transferListView.getSelectionModel().getSelectedItem();
            if (selected != null) {
                if (selected.transferId().equals(e.snapshot().transferId())) {
                    swarmVisualizer.renderSnapshot(e.snapshot());
                }
            } else if (!transfers.isEmpty() && transfers.getFirst().transferId().equals(e.snapshot().transferId())) {
                swarmVisualizer.renderSnapshot(e.snapshot());
            } else if (transfers.isEmpty()) {
                swarmVisualizer.renderSnapshot(e.snapshot());
            }
        }));

        // Hydrate any already-discovered peers or groups
        List<PeerInfo> existingPeers = services.getDiscoveryService().getDiscoveredPeers();
        existingPeers.forEach(this::upsertPeer);

        services.getGroupService().getMyGroups().thenAccept(myGroups -> Platform.runLater(() -> {
            if (myGroups != null) {
                myGroups.forEach(this::upsertGroup);
            }
        }));
    }

    private void updateStatusPills(AppEvent.NodeStatusEvent e) {
        nodeStatusBadge.getStyleClass().removeAll("online", "offline", "warn");
        if (e.running()) {
            nodeStatusBadge.setText("P2P: Online");
            nodeStatusBadge.getStyleClass().add("online");
            if (services != null) {
                PeerInfo local = services.getP2pNodeService().getLocalPeer();
                localPeerAddressLabel.setText(local.ipAddress() + ":" + local.controlPort());
            }
        } else {
            nodeStatusBadge.setText("P2P: Offline");
            nodeStatusBadge.getStyleClass().add("offline");
        }

        mongoStatusBadge.getStyleClass().removeAll("online", "offline", "warn");
        if (e.mongoConnected()) {
            mongoStatusBadge.setText("MongoDB: Connected");
            mongoStatusBadge.getStyleClass().add("online");
            // Re-hydrate persisted groups & transfer history once MongoDB finishes connecting
            if (services != null) {
                services.getGroupService().getMyGroups().thenAccept(myGroups -> Platform.runLater(() -> {
                    if (myGroups != null) {
                        myGroups.forEach(this::upsertGroup);
                    }
                }));
                historyPane.refresh();
            }
        } else {
            mongoStatusBadge.setText("MongoDB: Offline");
            mongoStatusBadge.getStyleClass().add("warn");
        }
    }

    private void upsertPeer(PeerInfo peer) {
        for (int i = 0; i < peers.size(); i++) {
            if (peers.get(i).peerId().equals(peer.peerId())) {
                peers.set(i, peer);
                if (!activeIsGroup && peer.peerId().equals(activeConversationId)) {
                    activeChatSubtitle.setText(formatPeerSubtitle(peer));
                }
                return;
            }
        }
        peers.add(peer);
        peerCountBadge.setText(String.valueOf(peers.size()));
    }

    private void upsertGroup(GroupRoom group) {
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).groupId().equals(group.groupId())) {
                groups.set(i, group);
                if (activeIsGroup && group.groupId().equals(activeConversationId)) {
                    activeChatTitle.setText("Group — " + group.name());
                    activeChatSubtitle.setText(group.memberPeerIds().size() + " members • Mesh P2P");
                }
                return;
            }
        }
        groups.add(group);
        groupCountBadge.setText(String.valueOf(groups.size()));
    }

    private void upsertTransfer(FileTransferTask task) {
        for (int i = 0; i < transfers.size(); i++) {
            if (transfers.get(i).transferId().equals(task.transferId())) {
                transfers.set(i, task);
                return;
            }
        }
        transfers.addFirst(task);
    }

    private static String formatPeerSubtitle(PeerInfo peer) {
        String rttText = peer.rttLatencyMs() < 0 ? "—" : (peer.rttLatencyMs() + " ms");
        return String.format("%s:%d • RTT %s • %s",
                peer.ipAddress(), peer.controlPort(), rttText, peer.status());
    }

    private void applySidebarFilter(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        filteredPeers.setPredicate(p -> query.isEmpty()
                || p.displayName().toLowerCase(Locale.ROOT).contains(query)
                || p.ipAddress().toLowerCase(Locale.ROOT).contains(query));
        filteredGroups.setPredicate(g -> query.isEmpty()
                || g.name().toLowerCase(Locale.ROOT).contains(query));
    }

    private void openPeerChat(PeerInfo peer) {
        activeConversationId = peer.peerId();
        activeIsGroup = false;
        unreadCounts.remove(activeConversationId);
        peerListView.refresh();
        setGroupButtonVisible(false);
        activeChatTitle.setText("P2P Direct — " + peer.displayName());
        activeChatSubtitle.setText(formatPeerSubtitle(peer));
        loadConversationHistory(activeConversationId);
        switchSection(NavSection.CHAT);
    }

    private void openGroupChat(GroupRoom group) {
        activeConversationId = group.groupId();
        activeIsGroup = true;
        unreadCounts.remove(activeConversationId);
        groupListView.refresh();
        setGroupButtonVisible(true);
        activeChatTitle.setText("Group — " + group.name());
        activeChatSubtitle.setText(group.memberPeerIds().size() + " members • Mesh P2P");
        loadConversationHistory(activeConversationId);
        switchSection(NavSection.CHAT);
    }

    private void setGroupButtonVisible(boolean visible) {
        if (manageGroupBtn != null) {
            manageGroupBtn.setVisible(visible);
            manageGroupBtn.setManaged(visible);
        }
    }

    private void loadConversationHistory(String conversationId) {
        if (services == null) {
            return;
        }
        services.getChatService().getConversationHistory(conversationId, 100)
                .thenAccept(history -> Platform.runLater(() -> {
                    if (conversationId.equals(activeConversationId) && history != null) {
                        messages.setAll(history);
                    }
                }));
    }

    private void switchSection(NavSection section) {
        setViewVisible(chatDropContainer, section == NavSection.CHAT);
        setViewVisible(radarContainer, section == NavSection.RADAR);
        setViewVisible(historyContainer, section == NavSection.HISTORY);
        setViewVisible(settingsContainer, section == NavSection.SETTINGS);

        setRailActive(navChatBtn, section == NavSection.CHAT);
        setRailActive(navRadarBtn, section == NavSection.RADAR);
        setRailActive(navHistoryBtn, section == NavSection.HISTORY);
        setRailActive(navSettingsBtn, section == NavSection.SETTINGS);

        if (section == NavSection.RADAR) {
            localRadarPane.startAnimation();
            setGroupButtonVisible(false);
            activeChatTitle.setText("Local Radar");
            activeChatSubtitle.setText("UDP LAN Discovery & Manual IP:Port Connection");
        } else {
            localRadarPane.stopAnimation();
            if (section == NavSection.HISTORY) {
                setGroupButtonVisible(false);
                activeChatTitle.setText("Transfer History");
                activeChatSubtitle.setText("Searchable transfer history & audit log");
                historyPane.refresh();
            } else if (section == NavSection.SETTINGS) {
                setGroupButtonVisible(false);
                activeChatTitle.setText("Settings");
                activeChatSubtitle.setText("Theme, node identity & storage preferences");
            } else {
                setGroupButtonVisible(activeIsGroup);
            }
        }
    }

    private void setViewVisible(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    private void setRailActive(Button button, boolean active) {
        button.getStyleClass().remove("active");
        if (active) {
            button.getStyleClass().add("active");
        }
    }

    private HBox buildPeerRow(PeerInfo peer) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("peer-row-card");

        StackPane avatar = new StackPane();
        avatar.getStyleClass().add("avatar-circle");
        String initial = peer.displayName().isBlank()
                ? "P"
                : peer.displayName().substring(0, 1).toUpperCase(Locale.ROOT);
        Label avatarLbl = new Label(initial);
        avatarLbl.getStyleClass().add("avatar-circle-label");
        avatar.getChildren().add(avatarLbl);

        VBox textCol = new VBox(2);
        HBox.setHgrow(textCol, Priority.ALWAYS);
        Label nameLbl = new Label(peer.displayName());
        nameLbl.getStyleClass().add("primary-text");
        Label ipLbl = new Label(peer.ipAddress() + ":" + peer.controlPort());
        ipLbl.getStyleClass().add("muted-text");
        textCol.getChildren().addAll(nameLbl, ipLbl);

        long rtt = peer.rttLatencyMs();
        Label rttBadge = new Label(rtt < 0 ? "—" : (rtt + "ms"));
        rttBadge.getStyleClass().add("latency-pill");
        if (rtt >= 0) {
            rttBadge.getStyleClass().add(rtt < 30 ? "latency-good" : (rtt < 100 ? "latency-medium" : "latency-high"));
        }

        row.getChildren().addAll(avatar, textCol, rttBadge);
        int unread = unreadCounts.getOrDefault(peer.peerId(), 0);
        if (unread > 0) {
            Label unreadLbl = new Label(String.valueOf(unread));
            unreadLbl.getStyleClass().add("unread-badge");
            row.getChildren().add(unreadLbl);
        }
        return row;
    }

    private HBox buildGroupRow(GroupRoom group) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("peer-row-card");

        StackPane avatar = new StackPane();
        avatar.getStyleClass().addAll("avatar-circle", "avatar-circle-group");
        avatar.getChildren().add(new FontIcon(Feather.USERS));

        VBox textCol = new VBox(2);
        HBox.setHgrow(textCol, Priority.ALWAYS);
        Label nameLbl = new Label(group.name());
        nameLbl.getStyleClass().add("primary-text");
        Label membersLbl = new Label(group.memberPeerIds().size() + " members");
        membersLbl.getStyleClass().add("muted-text");
        textCol.getChildren().addAll(nameLbl, membersLbl);

        row.getChildren().addAll(avatar, textCol);
        int unread = unreadCounts.getOrDefault(group.groupId(), 0);
        if (unread > 0) {
            Label unreadLbl = new Label(String.valueOf(unread));
            unreadLbl.getStyleClass().add("unread-badge");
            row.getChildren().add(unreadLbl);
        }
        return row;
    }

    private Label createSidebarPlaceholder(String text) {
        Label lbl = new Label(text);
        lbl.getStyleClass().add("muted-text");
        lbl.setWrapText(true);
        return lbl;
    }

    private void setupDragAndDrop() {
        chatDropContainer.setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
                setDropOverlayVisible(true);
            }
            event.consume();
        });

        chatDropContainer.setOnDragExited(event -> {
            setDropOverlayVisible(false);
            event.consume();
        });

        chatDropContainer.setOnDragDropped(event -> {
            Dragboard db = event.getDragboard();
            boolean success = false;
            setDropOverlayVisible(false);
            if (db.hasFiles() && services != null) {
                List<Path> paths = db.getFiles().stream().map(File::toPath).toList();
                // Defer modal dialog out of DragDropped so OS drag session completes cleanly
                Platform.runLater(() -> dispatchTransferPaths(paths));
                success = true;
            }
            event.setDropCompleted(success);
            event.consume();
        });
    }

    private void setDropOverlayVisible(boolean visible) {
        if (dropOverlay != null) {
            dropOverlay.setVisible(visible);
            dropOverlay.setManaged(visible);
        }
    }

    private void dispatchTransferPaths(List<Path> paths) {
        if (services == null || paths == null || paths.isEmpty()) {
            return;
        }
        if (!ensureConversationSelected()) {
            return;
        }
        boolean hasFolder = paths.stream().anyMatch(Files::isDirectory);
        if (hasFolder) {
            Window owner = rootPane.getScene() != null ? rootPane.getScene().getWindow() : null;
            String targetName = activeChatTitle.getText() != null ? activeChatTitle.getText() : activeConversationId;
            if (!FolderZipConfirmDialog.confirm(owner, targetName, paths)) {
                return;
            }
        }
        services.getFileTransferService().sendPaths(activeConversationId, activeIsGroup, paths)
                .whenComplete((tasks, err) -> {
                    if (err != null) {
                        Platform.runLater(() -> showWarning("File Transfer Error", extractErrorMessage(err)));
                    }
                });
    }

    @FXML
    private void onShowChatView() {
        switchSection(NavSection.CHAT);
    }

    @FXML
    private void onShowRadarView() {
        switchSection(NavSection.RADAR);
    }

    @FXML
    private void onShowHistoryView() {
        switchSection(NavSection.HISTORY);
    }

    @FXML
    private void onShowSettingsView() {
        switchSection(NavSection.SETTINGS);
    }

    @FXML
    private void onToggleTheme() {
        themeManager.toggleTheme();
    }

    @FXML
    private void onToggleInspector() {
        inspectorVisible = !inspectorVisible;
        inspectorContainer.setVisible(inspectorVisible);
        inspectorContainer.setManaged(inspectorVisible);
    }

    @FXML
    private void onOpenManualConnect() {
        if (services == null) {
            return;
        }
        Window owner = rootPane.getScene() != null ? rootPane.getScene().getWindow() : null;
        ManualConnectDialog.showAndConnect(owner, services.getP2pNodeService(), peer -> {
            upsertPeer(peer);
            peerListView.getSelectionModel().select(peer);
            openPeerChat(peer);
            log.info("Manually connected to peer {} ({}:{})", peer.displayName(), peer.ipAddress(), peer.controlPort());
        });
    }

    @FXML
    private void onScanRadar() {
        if (services == null) {
            return;
        }
        localRadarPane.setScanning(true);
        services.getDiscoveryService().scanNow().whenComplete((found, err) -> Platform.runLater(() -> {
            localRadarPane.setScanning(false);
            if (err != null) {
                log.warn("Radar scan completed with error: {}", err.getMessage());
                return;
            }
            if (found != null) {
                found.forEach(this::upsertPeer);
            }
        }));
    }

    @FXML
    private void onToggleIconPicker() {
        if (iconPicker != null && emojiPickerButton != null) {
            iconPicker.showAbove(emojiPickerButton);
        }
    }

    @FXML
    private void onSendQuickLike() {
        if (services != null) {
            services.getChatService().sendText(activeConversationId, activeIsGroup, "👍");
        }
    }

    @FXML
    private void onSendText() {
        if (services == null) {
            return;
        }
        String text = messageInput.getText();
        if (text == null || text.isBlank()) {
            return;
        }
        if (!ensureConversationSelected()) {
            return;
        }
        String trimmed = text.trim();
        messageInput.clear();
        services.getChatService().sendText(activeConversationId, activeIsGroup, trimmed)
                .whenComplete((msg, err) -> {
                    if (err != null) {
                        Platform.runLater(() -> showWarning("Message Not Sent", extractErrorMessage(err)));
                    }
                });
    }

    @FXML
    private void onAttachFile() {
        if (services == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select File(s) to Send via P2P");
        List<File> files = chooser.showOpenMultipleDialog(chatDropContainer.getScene().getWindow());
        if (files != null && !files.isEmpty()) {
            dispatchTransferPaths(files.stream().map(File::toPath).toList());
        }
    }

    @FXML
    private void onAttachFolder() {
        if (services == null) {
            return;
        }
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle("Select Folder to Compress & Send via P2P");
        File dir = chooser.showDialog(chatDropContainer.getScene().getWindow());
        if (dir != null) {
            dispatchTransferPaths(List.of(dir.toPath()));
        }
    }

    @FXML
    private void onAttachImage() {
        if (services == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select Image to Send Inline via P2P");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.webp", "*.bmp")
        );
        File imageFile = chooser.showOpenDialog(chatDropContainer.getScene().getWindow());
        if (imageFile != null && ensureConversationSelected()) {
            services.getChatService().sendImage(activeConversationId, activeIsGroup, imageFile.toPath())
                    .whenComplete((msg, err) -> {
                        if (err != null) {
                            Platform.runLater(() -> showWarning("Image Not Sent", extractErrorMessage(err)));
                        }
                    });
        }
    }

    @FXML
    private void onCreateGroup() {
        if (services == null) {
            return;
        }
        Window owner = rootPane.getScene() != null ? rootPane.getScene().getWindow() : null;
        GroupDialog.showCreateGroup(owner, List.copyOf(peers), services.getGroupService(), room -> {
            upsertGroup(room);
            groupListView.getSelectionModel().select(room);
            openGroupChat(room);
        });
    }

    @FXML
    private void onManageGroup() {
        if (services == null || !activeIsGroup) {
            return;
        }
        GroupRoom current = groups.stream()
                .filter(g -> g.groupId().equals(activeConversationId))
                .findFirst()
                .orElse(null);
        if (current == null) {
            return;
        }
        Window owner = rootPane.getScene() != null ? rootPane.getScene().getWindow() : null;
        GroupDialog.showManageGroup(
                owner,
                current,
                List.copyOf(peers),
                services.getGroupService(),
                updated -> {
                    upsertGroup(updated);
                    openGroupChat(updated);
                },
                leftGroupId -> {
                    groups.removeIf(g -> g.groupId().equals(leftGroupId));
                    groupCountBadge.setText(String.valueOf(groups.size()));
                    activeIsGroup = false;
                    activeConversationId = "local-sandbox";
                    setGroupButtonVisible(false);
                    activeChatTitle.setText("Pure P2P Workspace");
                    activeChatSubtitle.setText("Select a peer from Sidebar or Local Radar to start");
                }
        );
    }

    @FXML
    private void onToggleVoiceRecord() {
        if (services == null) {
            return;
        }
        var voice = services.getVoiceService();
        if (!voice.isRecording()) {
            if (!ensureConversationSelected()) {
                return;
            }
            try {
                voice.startRecording();
                startVoiceTimerUi();
            } catch (Exception ex) {
                showWarning("Microphone Unavailable", extractErrorMessage(ex));
            }
        } else {
            stopVoiceTimerUi();
            voice.stopRecording().whenComplete((recorded, err) -> {
                if (err != null) {
                    Platform.runLater(() -> showWarning("Voice Recording Error", extractErrorMessage(err)));
                    return;
                }
                if (recorded != null) {
                    services.getChatService().sendVoice(
                            activeConversationId,
                            activeIsGroup,
                            recorded.audioFilePath(),
                            recorded.durationSeconds()
                    ).whenComplete((msg, sendErr) -> {
                        if (sendErr != null) {
                            Platform.runLater(() -> showWarning("Voice Not Sent", extractErrorMessage(sendErr)));
                        }
                    });
                }
            });
        }
    }

    public void shutdown() {
        stopVoiceTimerUi();
        localRadarPane.stopAnimation();
        mediaPreviewPane.disposeMediaPlayer();
    }

    private boolean ensureConversationSelected() {
        if (activeConversationId == null || activeConversationId.isBlank() || "local-sandbox".equals(activeConversationId)) {
            showWarning("No Recipient Selected",
                    "Please select a peer from the Sidebar / Local Radar or open a Group first.");
            return false;
        }
        return true;
    }

    private void showWarning(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        if (rootPane != null && rootPane.getScene() != null && rootPane.getScene().getWindow() != null) {
            alert.initOwner(rootPane.getScene().getWindow());
        }
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.show();
    }

    private static String extractErrorMessage(Throwable err) {
        Throwable cause = err;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }

    @FXML
    private void onCancelVoiceRecord() {
        if (services == null) {
            return;
        }
        stopVoiceTimerUi();
        services.getVoiceService().cancelRecording();
    }

    private void ensureInspectorVisible() {
        if (!inspectorVisible) {
            onToggleInspector();
        }
    }

    private void startVoiceTimerUi() {
        voiceElapsedSeconds = 0;
        voiceTimerLabel.setText("00:00");
        voiceRecordingBar.setVisible(true);
        voiceRecordingBar.setManaged(true);
        recordVoiceButton.setText("Stop");

        if (voiceTimerTimeline != null) {
            voiceTimerTimeline.stop();
        }
        voiceTimerTimeline = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
            voiceElapsedSeconds++;
            int mins = voiceElapsedSeconds / 60;
            int secs = voiceElapsedSeconds % 60;
            voiceTimerLabel.setText(String.format("%02d:%02d", mins, secs));
            recordingDot.setOpacity(voiceElapsedSeconds % 2 == 0 ? 1.0 : 0.35);
        }));
        voiceTimerTimeline.setCycleCount(Animation.INDEFINITE);
        voiceTimerTimeline.play();

        startVoiceWaveAnimation();
    }

    private void startVoiceWaveAnimation() {
        if (voiceWaveBox == null) {
            return;
        }
        voiceWaveBox.getChildren().clear();
        Rectangle[] bars = new Rectangle[7];
        for (int i = 0; i < bars.length; i++) {
            bars[i] = new Rectangle(3, 6 + (i % 3) * 4);
            bars[i].getStyleClass().add("voice-wave-bar");
            voiceWaveBox.getChildren().add(bars[i]);
        }
        if (voiceWaveTimeline != null) {
            voiceWaveTimeline.stop();
        }
        voiceWaveTimeline = new Timeline(new KeyFrame(Duration.millis(140), e -> {
            for (int i = 0; i < bars.length; i++) {
                double h = 5.0 + Math.random() * 12.0;
                bars[i].setHeight(h);
            }
        }));
        voiceWaveTimeline.setCycleCount(Animation.INDEFINITE);
        voiceWaveTimeline.play();
    }

    private void stopVoiceTimerUi() {
        if (voiceTimerTimeline != null) {
            voiceTimerTimeline.stop();
            voiceTimerTimeline = null;
        }
        if (voiceWaveTimeline != null) {
            voiceWaveTimeline.stop();
            voiceWaveTimeline = null;
        }
        voiceRecordingBar.setVisible(false);
        voiceRecordingBar.setManaged(false);
        recordVoiceButton.setText("Voice");
        recordingDot.setOpacity(1.0);
    }

    private void openPathInDesktop(Path path) {
        if (path == null) {
            return;
        }
        Thread.ofVirtual().start(() -> {
            try {
                if (Files.exists(path) && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(path.toFile());
                }
            } catch (Exception ex) {
                log.warn("Failed to open path {}: {}", path, ex.getMessage());
            }
        });
    }
}
