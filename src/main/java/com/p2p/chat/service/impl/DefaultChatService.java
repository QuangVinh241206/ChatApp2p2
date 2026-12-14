package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.MessageType;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.service.ChatService;
import com.p2p.chat.service.P2pNodeService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Starter implementation of {@link ChatService}.
 * TODO [Backend]: Send real P2P packets via TCP peer sockets and persist messages via ChatRepository (MongoDB).
 */
public final class DefaultChatService implements ChatService {

    private final P2pNodeService nodeService;
    private final AppEventBus eventBus;
    private final Map<String, List<ChatMessage>> localMessageCache = new ConcurrentHashMap<>();

    public DefaultChatService(P2pNodeService nodeService, AppEventBus eventBus) {
        this.nodeService = nodeService;
        this.eventBus = eventBus;
    }

    @Override
    public CompletableFuture<ChatMessage> sendText(String targetId, boolean isGroup, String text) {
        return CompletableFuture.supplyAsync(() -> {
            PeerInfo me = nodeService.getLocalPeer();
            ChatMessage msg = new ChatMessage(
                    UUID.randomUUID().toString(),
                    targetId,
                    isGroup,
                    me.peerId(),
                    me.displayName(),
                    MessageType.TEXT,
                    text,
                    null,
                    null,
                    0L,
                    0,
                    null,
                    Instant.now()
            );
            recordAndPublish(msg);
            return msg;
        });
    }

    @Override
    public CompletableFuture<ChatMessage> sendImage(String targetId, boolean isGroup, Path imagePath) {
        return CompletableFuture.supplyAsync(() -> {
            PeerInfo me = nodeService.getLocalPeer();
            long size = safeFileSize(imagePath);
            ChatMessage msg = new ChatMessage(
                    UUID.randomUUID().toString(),
                    targetId,
                    isGroup,
                    me.peerId(),
                    me.displayName(),
                    MessageType.IMAGE,
                    null,
                    imagePath.toAbsolutePath().toString(),
                    imagePath.getFileName().toString(),
                    size,
                    0,
                    null,
                    Instant.now()
            );
            recordAndPublish(msg);
            return msg;
        });
    }

    @Override
    public CompletableFuture<ChatMessage> sendVoice(String targetId, boolean isGroup, Path voiceAudioPath, int durationSeconds) {
        return CompletableFuture.supplyAsync(() -> {
            PeerInfo me = nodeService.getLocalPeer();
            long size = safeFileSize(voiceAudioPath);
            ChatMessage msg = new ChatMessage(
                    UUID.randomUUID().toString(),
                    targetId,
                    isGroup,
                    me.peerId(),
                    me.displayName(),
                    MessageType.VOICE,
                    null,
                    voiceAudioPath.toAbsolutePath().toString(),
                    voiceAudioPath.getFileName().toString(),
                    size,
                    durationSeconds,
                    null,
                    Instant.now()
            );
            recordAndPublish(msg);
            return msg;
        });
    }

    @Override
    public CompletableFuture<List<ChatMessage>> getConversationHistory(String conversationId, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            List<ChatMessage> cached = localMessageCache.getOrDefault(conversationId, List.of());
            int from = Math.max(0, cached.size() - limit);
            return List.copyOf(cached.subList(from, cached.size()));
        });
    }

    private void recordAndPublish(ChatMessage msg) {
        localMessageCache.computeIfAbsent(msg.conversationId(), ignored -> new CopyOnWriteArrayList<>()).add(msg);
        eventBus.publish(new AppEvent.MessageReceivedEvent(msg));
    }

    private long safeFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }
}
