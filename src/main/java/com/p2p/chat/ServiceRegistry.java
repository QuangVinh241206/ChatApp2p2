package com.p2p.chat;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.discovery.UdpRadarService;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.network.tcp.TcpControlServer;
import com.p2p.chat.service.ChatService;
import com.p2p.chat.service.DiscoveryService;
import com.p2p.chat.service.FileTransferService;
import com.p2p.chat.service.GroupService;
import com.p2p.chat.service.HistoryService;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.service.VoiceService;
import com.p2p.chat.service.impl.DefaultChatService;
import com.p2p.chat.service.impl.DefaultDiscoveryService;
import com.p2p.chat.service.impl.DefaultFileTransferService;
import com.p2p.chat.service.impl.DefaultGroupService;
import com.p2p.chat.service.impl.DefaultHistoryService;
import com.p2p.chat.service.impl.DefaultP2pNodeService;
import com.p2p.chat.service.impl.DefaultVoiceService;
import com.p2p.chat.storage.ChatRepository;
import com.p2p.chat.storage.GroupRepository;
import com.p2p.chat.storage.MongoChatRepository;
import com.p2p.chat.storage.MongoConnectionManager;
import com.p2p.chat.storage.MongoGroupRepository;
import com.p2p.chat.storage.MongoTransferCheckpointRepository;
import com.p2p.chat.storage.MongoTransferHistoryRepository;
import com.p2p.chat.storage.TransferCheckpointRepository;
import com.p2p.chat.storage.TransferHistoryRepository;
import com.p2p.chat.transfer.ChunkTransferEngine;
import com.p2p.chat.transfer.TransferCheckpointStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * Lightweight composition root wiring Backend services and exposing only Shared Service interfaces to the Frontend.
 */
public final class ServiceRegistry {

    private static final Logger log = LoggerFactory.getLogger(ServiceRegistry.class);

    private final AppConfig config;
    private final AppEventBus eventBus;
    private final MongoConnectionManager mongoConnectionManager;
    private final P2pNodeService p2pNodeService;
    private final DiscoveryService discoveryService;
    private final ChatService chatService;
    private final ChunkTransferEngine chunkTransferEngine;
    private final FileTransferService fileTransferService;
    private final GroupService groupService;
    private final HistoryService historyService;
    private final VoiceService voiceService;

    public ServiceRegistry() {
        this.config = new AppConfig();
        this.eventBus = new AppEventBus();
        this.mongoConnectionManager = new MongoConnectionManager(config);

        // ---- Phase 1 network stack (Backend) ----
        LocalIdentity identity = LocalIdentity.fromConfig(config);
        PeerDirectory peerDirectory = new PeerDirectory(
                peer -> eventBus.publish(new AppEvent.PeerDiscoveredEvent(peer)),
                peerId -> eventBus.publish(new AppEvent.PeerLostEvent(peerId))
        );
        PeerConnectionManager connectionManager = new PeerConnectionManager(
                identity,
                peerDirectory,
                config.getInt("p2p.heartbeat.interval.ms", null, PeerConnectionManager.DEFAULT_HEARTBEAT_INTERVAL_MS),
                config.getInt("p2p.handshake.timeout.ms", null, PeerConnectionManager.DEFAULT_HANDSHAKE_TIMEOUT_MS)
        );
        TcpControlServer tcpServer = new TcpControlServer(config.getControlPort(), connectionManager);
        UdpRadarService udpRadar = new UdpRadarService(
                config.getDiscoveryPort(),
                config.getBroadcastIntervalMs(),
                config.getPeerTimeoutMs(),
                identity,
                peerDirectory
        );

        // ---- Phase 4 MongoDB repositories (Backend) ----
        ChatRepository chatRepository = new MongoChatRepository(mongoConnectionManager);
        GroupRepository groupRepository = new MongoGroupRepository(mongoConnectionManager);
        TransferHistoryRepository historyRepository = new MongoTransferHistoryRepository(mongoConnectionManager);
        TransferCheckpointRepository checkpointRepository = new MongoTransferCheckpointRepository(mongoConnectionManager);

        // ---- Phase 2 transfer engine (Backend) ----
        TransferCheckpointStore checkpointStore = new TransferCheckpointStore(
                config.getTempDir(), checkpointRepository);
        this.chunkTransferEngine = new ChunkTransferEngine(
                config, eventBus, connectionManager, peerDirectory, checkpointStore);

        this.p2pNodeService = new DefaultP2pNodeService(
                config, eventBus, identity, tcpServer, connectionManager, mongoConnectionManager);
        this.discoveryService = new DefaultDiscoveryService(udpRadar, peerDirectory);

        // ---- Phase 3 group, chat & voice services (Backend) ----
        DefaultGroupService defaultGroupService = new DefaultGroupService(
                p2pNodeService, eventBus, connectionManager, peerDirectory, groupRepository);
        this.groupService = defaultGroupService;
        this.chatService = new DefaultChatService(
                config, p2pNodeService, eventBus, connectionManager, peerDirectory, defaultGroupService, chatRepository);
        this.fileTransferService = new DefaultFileTransferService(chunkTransferEngine, defaultGroupService);
        this.historyService = new DefaultHistoryService(historyRepository, eventBus, fileTransferService);
        this.voiceService = new DefaultVoiceService(config);
    }

    public AppConfig getConfig() {
        return config;
    }

    public AppEventBus getEventBus() {
        return eventBus;
    }

    public P2pNodeService getP2pNodeService() {
        return p2pNodeService;
    }

    public DiscoveryService getDiscoveryService() {
        return discoveryService;
    }

    public ChatService getChatService() {
        return chatService;
    }

    public FileTransferService getFileTransferService() {
        return fileTransferService;
    }

    public GroupService getGroupService() {
        return groupService;
    }

    public HistoryService getHistoryService() {
        return historyService;
    }

    public VoiceService getVoiceService() {
        return voiceService;
    }

    /**
     * Starts the TCP node first; the radar only advertises us once the control port is really bound.
     */
    public void startAll() {
        p2pNodeService.startNode().whenComplete((ignored, error) -> {
            if (!p2pNodeService.isRunning()) {
                log.warn("P2P node is not running; Local Radar not started");
                return;
            }
            try {
                discoveryService.startRadar();
            } catch (RuntimeException e) {
                log.error("Local Radar failed to start: {}", e.getMessage());
            }
        });
    }

    public void shutdownAll() {
        chunkTransferEngine.close();
        discoveryService.stopRadar();
        try {
            p2pNodeService.stopNode().get(3, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("P2P node did not stop cleanly: {}", e.toString());
        }
    }
}
