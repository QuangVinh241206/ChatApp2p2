package com.p2p.chat.ui.controller;

import com.p2p.chat.ServiceRegistry;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.ui.component.LiveMediaPreviewPane;
import com.p2p.chat.ui.component.SwarmVisualizerView;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * Frontend-owned main shell controller.
 * Communicates with Backend strictly through {@link ServiceRegistry} interfaces and {@link com.p2p.chat.event.AppEventBus}.
 * TODO [Frontend]: Extract modular views/controllers for Local Radar animation, Group Manager, History Table, and Settings.
 */
public final class MainController {

    @FXML
    private Label localPeerLabel;
    @FXML
    private Label nodeStatusBadge;
    @FXML
    private Label mongoStatusBadge;
    @FXML
    private Label activeChatTitle;
    @FXML
    private ListView<PeerInfo> peerListView;
    @FXML
    private ListView<ChatMessage> chatListView;
    @FXML
    private ListView<FileTransferTask> transferListView;
    @FXML
    private TextField messageInput;
    @FXML
    private VBox chatDropContainer;
    @FXML
    private VBox inspectorContainer;
    @FXML
    private Button recordVoiceButton;

    private final ObservableList<PeerInfo> peers = FXCollections.observableArrayList();
    private final ObservableList<ChatMessage> messages = FXCollections.observableArrayList();
    private final ObservableList<FileTransferTask> transfers = FXCollections.observableArrayList();

    private final SwarmVisualizerView swarmVisualizer = new SwarmVisualizerView();
    private final LiveMediaPreviewPane mediaPreviewPane = new LiveMediaPreviewPane();

    private ServiceRegistry services;
    private String activeConversationId = "local-sandbox";
    private boolean activeIsGroup = false;

    @FXML
    public void initialize() {
        peerListView.setItems(peers);
        peerListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(PeerInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.displayName() + " (" + item.ipAddress() + ")");
            }
        });
        peerListView.getSelectionModel().selectedItemProperty().addListener((obs, oldPeer, newPeer) -> {
            if (newPeer != null) {
                activeConversationId = newPeer.peerId();
                activeIsGroup = false;
                activeChatTitle.setText("P2P Direct — " + newPeer.displayName());
            }
        });

        chatListView.setItems(messages);
        chatListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(ChatMessage msg, boolean empty) {
                super.updateItem(msg, empty);
                if (empty || msg == null) {
                    setText(null);
                    return;
                }
                String body = switch (msg.type()) {
                    case TEXT, SYSTEM -> msg.textContent();
                    case IMAGE -> "[Image] " + msg.attachmentName();
                    case VOICE -> "[Voice " + msg.voiceDurationSeconds() + "s] " + msg.attachmentName();
                    case FILE -> "[File] " + msg.attachmentName();
                    case FOLDER_ZIP -> "[Folder ZIP] " + msg.attachmentName();
                };
                setText(msg.senderName() + ": " + body);
            }
        });

        transferListView.setItems(transfers);
        transferListView.setCellFactory(ignored -> new ListCell<>() {
            @Override
            protected void updateItem(FileTransferTask task, boolean empty) {
                super.updateItem(task, empty);
                if (empty || task == null) {
                    setText(null);
                    return;
                }
                int pct = (int) Math.round(task.progress() * 100);
                setText(String.format("%s [%s] %d%%", task.fileName(), task.status(), pct));
            }
        });

        inspectorContainer.getChildren().addAll(swarmVisualizer, mediaPreviewPane);
        setupDragAndDrop();
    }

    public void initServices(ServiceRegistry services) {
        this.services = services;
        PeerInfo local = services.getP2pNodeService().getLocalPeer();
        localPeerLabel.setText(local.displayName() + " (" + local.ipAddress() + ":" + local.controlPort() + ")");

        var bus = services.getEventBus();
        bus.subscribe(AppEvent.NodeStatusEvent.class, e -> Platform.runLater(() -> {
            nodeStatusBadge.setText(e.running() ? "P2P: Online" : "P2P: Offline");
            mongoStatusBadge.setText(e.mongoConnected() ? "MongoDB: Connected" : "MongoDB: Offline");
        }));
        bus.subscribe(AppEvent.PeerDiscoveredEvent.class, e -> Platform.runLater(() -> {
            peers.removeIf(p -> p.peerId().equals(e.peer().peerId()));
            peers.add(e.peer());
        }));
        bus.subscribe(AppEvent.MessageReceivedEvent.class, e -> Platform.runLater(() -> {
            messages.add(e.message());
            if (e.message().attachmentPath() != null) {
                mediaPreviewPane.previewFile(Path.of(e.message().attachmentPath()));
            }
        }));
        bus.subscribe(AppEvent.TransferUpdatedEvent.class, e -> Platform.runLater(() -> {
            transfers.removeIf(t -> t.transferId().equals(e.task().transferId()));
            transfers.addFirst(e.task());
            services.getFileTransferService().getSwarmSnapshot(e.task().transferId())
                    .ifPresent(swarmVisualizer::renderSnapshot);
        }));
        bus.subscribe(AppEvent.SwarmSnapshotEvent.class, e -> Platform.runLater(() ->
                swarmVisualizer.renderSnapshot(e.snapshot())));
    }

    private void setupDragAndDrop() {
        chatDropContainer.setOnDragOver(event -> {
            Dragboard db = event.getDragboard();
            if (db.hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
                chatDropContainer.getStyleClass().add("drag-over");
            }
            event.consume();
        });

        chatDropContainer.setOnDragExited(event -> {
            chatDropContainer.getStyleClass().remove("drag-over");
            event.consume();
        });

        chatDropContainer.setOnDragDropped(event -> {
            Dragboard db = event.getDragboard();
            boolean success = false;
            if (db.hasFiles() && services != null) {
                List<Path> paths = db.getFiles().stream().map(File::toPath).toList();
                services.getFileTransferService().sendPaths(activeConversationId, activeIsGroup, paths);
                success = true;
            }
            chatDropContainer.getStyleClass().remove("drag-over");
            event.setDropCompleted(success);
            event.consume();
        });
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
        services.getChatService().sendText(activeConversationId, activeIsGroup, text.trim());
        messageInput.clear();
    }

    @FXML
    private void onScanRadar() {
        if (services != null) {
            services.getDiscoveryService().scanNow();
        }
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
            services.getFileTransferService().sendPaths(
                    activeConversationId,
                    activeIsGroup,
                    files.stream().map(File::toPath).toList()
            );
        }
    }

    @FXML
    private void onToggleVoiceRecord() {
        if (services == null) {
            return;
        }
        var voice = services.getVoiceService();
        if (!voice.isRecording()) {
            voice.startRecording();
            recordVoiceButton.setText("Stop Voice");
        } else {
            recordVoiceButton.setText("Voice");
            voice.stopRecording().thenAccept(recorded ->
                    services.getChatService().sendVoice(
                            activeConversationId,
                            activeIsGroup,
                            recorded.audioFilePath(),
                            recorded.durationSeconds()
                    ));
        }
    }
}
