package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.MessageType;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.protocol.ChatPayloads.MediaMessage;
import com.p2p.chat.network.protocol.ChatPayloads.TextMessage;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolCodec;
import com.p2p.chat.network.protocol.ProtocolFrame;
import com.p2p.chat.network.tcp.PeerConnection;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.service.ChatService;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.storage.ChatRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

/**
 * Concrete Phase 3 implementation of {@link ChatService}.
 * Sends and receives {@code CHAT_TEXT}, {@code CHAT_IMAGE}, and {@code CHAT_VOICE} frames directly over P2P TCP sockets,
 * supporting both 1-to-1 conversations and multi-peer group fan-out.
 */
public final class DefaultChatService implements ChatService {

    private static final Logger log = LoggerFactory.getLogger(DefaultChatService.class);
    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("p2p-chat-task").start(task);

    public record Options(
            Path mediaReceiveDir,
            long maxInlineImageBytes,
            long maxVoiceBytes
    ) {
        public static Options fromConfig(AppConfig config) {
            Objects.requireNonNull(config, "config");
            long maxImgMb = config.getInt("media.max.inline.image.mb", null, 15);
            long maxVoiceMb = config.getInt("media.voice.max.size.mb", null, 10);
            return new Options(
                    config.getDownloadDir(),
                    Math.min(ProtocolCodec.MAX_PAYLOAD_BYTES, maxImgMb * 1024L * 1024L),
                    Math.min(ProtocolCodec.MAX_PAYLOAD_BYTES, maxVoiceMb * 1024L * 1024L)
            );
        }
    }

    private final Options options;
    private final P2pNodeService nodeService;
    private final AppEventBus eventBus;
    private final PeerConnectionManager connectionManager;
    private final PeerDirectory peerDirectory;
    private final DefaultGroupService groupService;
    private final ChatRepository chatRepository;

    private final Map<String, List<ChatMessage>> localMessageCache = new ConcurrentHashMap<>();
    private final Set<String> seenMessageIds = ConcurrentHashMap.newKeySet();

    public DefaultChatService(
            AppConfig config,
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            DefaultGroupService groupService
    ) {
        this(Options.fromConfig(config), nodeService, eventBus, connectionManager, peerDirectory, groupService, null);
    }

    public DefaultChatService(
            AppConfig config,
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            DefaultGroupService groupService,
            ChatRepository chatRepository
    ) {
        this(Options.fromConfig(config), nodeService, eventBus, connectionManager, peerDirectory, groupService, chatRepository);
    }

    public DefaultChatService(
            Options options,
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            DefaultGroupService groupService
    ) {
        this(options, nodeService, eventBus, connectionManager, peerDirectory, groupService, null);
    }

    public DefaultChatService(
            Options options,
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            DefaultGroupService groupService,
            ChatRepository chatRepository
    ) {
        this.options = Objects.requireNonNull(options, "options");
        this.nodeService = Objects.requireNonNull(nodeService, "nodeService");
        this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager");
        this.peerDirectory = Objects.requireNonNull(peerDirectory, "peerDirectory");
        this.groupService = Objects.requireNonNull(groupService, "groupService");
        this.chatRepository = chatRepository;

        registerProtocolHandlers();
        eventBus.subscribe(AppEvent.TransferUpdatedEvent.class, this::onTransferCompletedForChat);
    }

    private void onTransferCompletedForChat(AppEvent.TransferUpdatedEvent event) {
        FileTransferTask task = event.task();
        if (task == null || task.status() != TransferStatus.COMPLETED) {
            return;
        }
        PeerInfo me = nodeService.getLocalPeer();
        boolean isSend = task.direction() == TransferDirection.SEND;
        String senderId = isSend ? me.peerId() : task.targetId();
        String senderName = isSend
                ? me.displayName()
                : (task.targetDisplayName() != null ? task.targetDisplayName() : task.targetId());
        String syntheticMsgId = "transfer-" + task.transferId() + "-" + task.direction().name();

        ChatMessage fileMsg = new ChatMessage(
                syntheticMsgId,
                task.targetId(),
                task.groupTransfer(),
                senderId,
                senderName,
                task.zippedFolder() ? MessageType.FOLDER_ZIP : MessageType.FILE,
                null,
                task.sourceOrTargetPath(),
                task.fileName(),
                task.totalBytes(),
                0,
                task.transferId(),
                task.updatedAt() != null ? task.updatedAt() : Instant.now()
        );
        recordAndPublish(fileMsg);
    }

    // ------------------------------------------------------------------ outbound API

    @Override
    public CompletableFuture<ChatMessage> sendText(String targetId, boolean isGroup, String text) {
        return CompletableFuture.supplyAsync(() -> {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("Message text must not be blank");
            }
            PeerInfo me = nodeService.getLocalPeer();
            String messageId = UUID.randomUUID().toString();
            Instant now = Instant.now();

            ProtocolFrame frame = ProtocolFrame.of(
                    PacketType.CHAT_TEXT,
                    new TextMessage(
                            messageId,
                            isGroup ? targetId : null,
                            isGroup,
                            me.peerId(),
                            me.displayName(),
                            text,
                            now
                    )
            );
            deliverFrame(targetId, isGroup, frame);

            ChatMessage msg = new ChatMessage(
                    messageId,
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
                    now
            );
            recordAndPublish(msg);
            return msg;
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<ChatMessage> sendImage(String targetId, boolean isGroup, Path imagePath) {
        return sendMedia(targetId, isGroup, imagePath, MessageType.IMAGE, PacketType.CHAT_IMAGE, 0,
                options.maxInlineImageBytes());
    }

    @Override
    public CompletableFuture<ChatMessage> sendVoice(
            String targetId,
            boolean isGroup,
            Path voiceAudioPath,
            int durationSeconds
    ) {
        return sendMedia(targetId, isGroup, voiceAudioPath, MessageType.VOICE, PacketType.CHAT_VOICE,
                Math.max(1, durationSeconds), options.maxVoiceBytes());
    }

    @Override
    public CompletableFuture<List<ChatMessage>> getConversationHistory(String conversationId, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            int safeLimit = Math.max(1, limit);
            if (chatRepository != null) {
                List<ChatMessage> persisted = chatRepository.findByConversation(conversationId, safeLimit);
                if (!persisted.isEmpty()) {
                    return persisted;
                }
            }
            List<ChatMessage> cached = localMessageCache.getOrDefault(conversationId, List.of());
            int from = Math.max(0, cached.size() - safeLimit);
            return List.copyOf(cached.subList(from, cached.size()));
        }, VIRTUAL);
    }

    private CompletableFuture<ChatMessage> sendMedia(
            String targetId,
            boolean isGroup,
            Path mediaPath,
            MessageType messageType,
            PacketType packetType,
            int voiceDurationSeconds,
            long maxBytes
    ) {
        return CompletableFuture.supplyAsync(() -> {
            if (mediaPath == null || !Files.isRegularFile(mediaPath)) {
                throw new IllegalArgumentException("Media file does not exist: " + mediaPath);
            }
            byte[] bytes;
            try {
                long size = Files.size(mediaPath);
                if (size <= 0) {
                    throw new IllegalArgumentException("Media file is empty: " + mediaPath);
                }
                if (size > maxBytes) {
                    throw new IllegalArgumentException(
                            String.format("Media file exceeds max size limit (%d bytes > %d bytes)", size, maxBytes));
                }
                bytes = Files.readAllBytes(mediaPath);
            } catch (IOException e) {
                throw new CompletionException("Failed reading media file " + mediaPath, e);
            }

            PeerInfo me = nodeService.getLocalPeer();
            String messageId = UUID.randomUUID().toString();
            String fileName = sanitizeFileName(mediaPath.getFileName().toString());
            Instant now = Instant.now();

            ProtocolFrame frame = ProtocolFrame.of(
                    packetType,
                    new MediaMessage(
                            messageId,
                            isGroup ? targetId : null,
                            isGroup,
                            me.peerId(),
                            me.displayName(),
                            fileName,
                            bytes.length,
                            voiceDurationSeconds,
                            now
                    ),
                    bytes
            );
            deliverFrame(targetId, isGroup, frame);

            ChatMessage msg = new ChatMessage(
                    messageId,
                    targetId,
                    isGroup,
                    me.peerId(),
                    me.displayName(),
                    messageType,
                    null,
                    mediaPath.toAbsolutePath().toString(),
                    fileName,
                    bytes.length,
                    voiceDurationSeconds,
                    null,
                    now
            );
            recordAndPublish(msg);
            return msg;
        }, VIRTUAL);
    }

    // ------------------------------------------------------------------ inbound handlers

    private void registerProtocolHandlers() {
        connectionManager.registerHandler(PacketType.CHAT_TEXT, this::onIncomingText);
        connectionManager.registerHandler(PacketType.CHAT_IMAGE, (from, frame) ->
                onIncomingMedia(from, frame, MessageType.IMAGE, "images"));
        connectionManager.registerHandler(PacketType.CHAT_VOICE, (from, frame) ->
                onIncomingMedia(from, frame, MessageType.VOICE, "voice"));
    }

    private void onIncomingText(PeerConnection from, ProtocolFrame frame) throws Exception {
        TextMessage payload = frame.header(TextMessage.class);
        if (payload == null || payload.messageId() == null) {
            return;
        }
        String senderId = payload.senderId() != null ? payload.senderId() : from.peerId();
        String senderName = payload.senderName() != null ? payload.senderName() : from.remotePeer().displayName();
        String conversationId = payload.groupMessage() && payload.groupId() != null
                ? payload.groupId()
                : senderId;

        ChatMessage msg = new ChatMessage(
                payload.messageId(),
                conversationId,
                payload.groupMessage(),
                senderId,
                senderName,
                MessageType.TEXT,
                payload.textContent(),
                null,
                null,
                0L,
                0,
                null,
                payload.timestamp() != null ? payload.timestamp() : Instant.now()
        );
        recordAndPublish(msg);
    }

    private void onIncomingMedia(
            PeerConnection from,
            ProtocolFrame frame,
            MessageType messageType,
            String subFolder
    ) throws Exception {
        MediaMessage payload = frame.header(MediaMessage.class);
        if (payload == null || payload.messageId() == null) {
            return;
        }
        byte[] data = frame.binaryPayload();
        Path targetDir = options.mediaReceiveDir().resolve(subFolder);
        Files.createDirectories(targetDir);

        String safeName = sanitizeFileName(payload.fileName() != null ? payload.fileName() : "media.bin");
        Path savedFile = resolveUniquePath(targetDir, payload.messageId().substring(0, Math.min(8, payload.messageId().length())) + "-" + safeName);
        Files.write(savedFile, data);

        String senderId = payload.senderId() != null ? payload.senderId() : from.peerId();
        String senderName = payload.senderName() != null ? payload.senderName() : from.remotePeer().displayName();
        String conversationId = payload.groupMessage() && payload.groupId() != null
                ? payload.groupId()
                : senderId;

        ChatMessage msg = new ChatMessage(
                payload.messageId(),
                conversationId,
                payload.groupMessage(),
                senderId,
                senderName,
                messageType,
                null,
                savedFile.toAbsolutePath().toString(),
                safeName,
                data.length,
                payload.voiceDurationSeconds(),
                null,
                payload.timestamp() != null ? payload.timestamp() : Instant.now()
        );
        recordAndPublish(msg);
        log.debug("Received {} '{}' ({} bytes) from {}", messageType, safeName, data.length, senderName);
    }

    // ------------------------------------------------------------------ delivery & caching

    private void deliverFrame(String targetId, boolean isGroup, ProtocolFrame frame) {
        if (!isGroup) {
            try {
                resolveConnection(targetId).send(frame);
            } catch (IOException e) {
                throw new CompletionException("Failed to send " + frame.type() + " to peer " + targetId, e);
            }
            return;
        }

        List<String> recipients = groupService.getRemoteMemberPeerIds(targetId);
        if (recipients.isEmpty()) {
            log.debug("Group {} has no remote members to fan out {}", targetId, frame.type());
            return;
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String peerId : recipients) {
            futures.add(CompletableFuture.runAsync(() -> {
                try {
                    resolveConnection(peerId).send(frame);
                } catch (IOException e) {
                    log.warn("Group fan-out {} to member {} failed: {}", frame.type(), peerId, e.getMessage());
                }
            }, VIRTUAL));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
    }

    private PeerConnection resolveConnection(String peerId) throws IOException {
        Optional<PeerConnection> existing = connectionManager.getConnection(peerId);
        if (existing.isPresent()) {
            return existing.get();
        }
        Optional<PeerInfo> known = peerDirectory.find(peerId);
        if (known.isPresent()) {
            return connectionManager.getOrConnect(known.get());
        }
        throw new IOException("Peer " + peerId + " is not connected or discovered");
    }

    private void recordAndPublish(ChatMessage msg) {
        if (!seenMessageIds.add(msg.messageId())) {
            return;
        }
        localMessageCache.computeIfAbsent(msg.conversationId(), ignored -> new CopyOnWriteArrayList<>()).add(msg);
        if (chatRepository != null) {
            chatRepository.save(msg);
        }
        eventBus.publish(new AppEvent.MessageReceivedEvent(msg));
    }

    private static String sanitizeFileName(String raw) {
        String name = Path.of(raw.replace('\\', '/')).getFileName().toString();
        return name.isBlank() ? "attachment.bin" : name;
    }

    private static Path resolveUniquePath(Path dir, String fileName) {
        Path candidate = dir.resolve(fileName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int i = 1;
        while (Files.exists(candidate)) {
            candidate = dir.resolve(base + "-" + i + ext);
            i++;
        }
        return candidate;
    }
}
