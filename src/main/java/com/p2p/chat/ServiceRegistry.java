package com.p2p.chat;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.network.TcpControlServer;
import com.p2p.chat.network.UdpRadarService;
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
import com.p2p.chat.storage.MongoConnectionManager;

/**
 * Lightweight composition root wiring Backend services and exposing only Shared Service interfaces to the Frontend.
 */
public final class ServiceRegistry {

    private final AppConfig config;
    private final AppEventBus eventBus;
    private final MongoConnectionManager mongoConnectionManager;
    private final P2pNodeService p2pNodeService;
    private final DiscoveryService discoveryService;
    private final ChatService chatService;
    private final FileTransferService fileTransferService;
    private final GroupService groupService;
    private final HistoryService historyService;
    private final VoiceService voiceService;

    public ServiceRegistry() {
        this.config = new AppConfig();
        this.eventBus = new AppEventBus();
        this.mongoConnectionManager = new MongoConnectionManager(config);

        TcpControlServer tcpServer = new TcpControlServer(config);
        UdpRadarService udpRadar = new UdpRadarService(config);

        this.p2pNodeService = new DefaultP2pNodeService(config, eventBus, tcpServer, mongoConnectionManager);
        this.discoveryService = new DefaultDiscoveryService(udpRadar, p2pNodeService, eventBus);
        this.chatService = new DefaultChatService(p2pNodeService, eventBus);
        this.fileTransferService = new DefaultFileTransferService(config, eventBus);
        this.groupService = new DefaultGroupService(p2pNodeService, eventBus);
        this.historyService = new DefaultHistoryService();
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

    public void startAll() {
        p2pNodeService.startNode();
        discoveryService.startRadar();
    }

    public void shutdownAll() {
        discoveryService.stopRadar();
        p2pNodeService.stopNode();
    }
}
