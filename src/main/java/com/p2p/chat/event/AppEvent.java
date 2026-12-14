package com.p2p.chat.event;

import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.model.SwarmChunkSnapshot;

/**
 * Sealed hierarchy of domain events published by the Backend and consumed by the JavaFX Frontend.
 * Frontend listeners MUST marshal UI updates onto the JavaFX Application Thread via {@code Platform.runLater}.
 */
public sealed interface AppEvent permits
        AppEvent.PeerDiscoveredEvent,
        AppEvent.PeerLostEvent,
        AppEvent.MessageReceivedEvent,
        AppEvent.TransferUpdatedEvent,
        AppEvent.SwarmSnapshotEvent,
        AppEvent.GroupUpdatedEvent,
        AppEvent.NodeStatusEvent {

    record PeerDiscoveredEvent(PeerInfo peer) implements AppEvent {}

    record PeerLostEvent(String peerId) implements AppEvent {}

    record MessageReceivedEvent(ChatMessage message) implements AppEvent {}

    record TransferUpdatedEvent(FileTransferTask task) implements AppEvent {}

    record SwarmSnapshotEvent(SwarmChunkSnapshot snapshot) implements AppEvent {}

    record GroupUpdatedEvent(GroupRoom group) implements AppEvent {}

    record NodeStatusEvent(boolean running, String statusMessage, boolean mongoConnected) implements AppEvent {}
}
