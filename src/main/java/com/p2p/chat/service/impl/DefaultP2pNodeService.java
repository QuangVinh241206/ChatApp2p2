package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.TcpControlServer;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.storage.MongoConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Starter implementation of {@link P2pNodeService}.
 * Backend Member A owns expanding peer handshake, socket pool management, and reconnect logic.
 */
public final class DefaultP2pNodeService implements P2pNodeService {

    private static final Logger log = LoggerFactory.getLogger(DefaultP2pNodeService.class);

    private final AppConfig config;
    private final AppEventBus eventBus;
    private final TcpControlServer tcpControlServer;
    private final MongoConnectionManager mongoManager;
    private final PeerInfo localPeer;

    public DefaultP2pNodeService(
            AppConfig config,
            AppEventBus eventBus,
            TcpControlServer tcpControlServer,
            MongoConnectionManager mongoManager
    ) {
        this.config = config;
        this.eventBus = eventBus;
        this.tcpControlServer = tcpControlServer;
        this.mongoManager = mongoManager;
        this.localPeer = createLocalPeer();
    }

    private PeerInfo createLocalPeer() {
        String ip = "127.0.0.1";
        try {
            ip = InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ignored) {
        }
        return new PeerInfo(
                UUID.randomUUID().toString().substring(0, 8),
                config.getDisplayName(),
                ip,
                config.getControlPort(),
                config.getTransferPort(),
                PeerInfo.PeerStatus.ONLINE,
                0L,
                Instant.now()
        );
    }

    @Override
    public CompletableFuture<Void> startNode() {
        return CompletableFuture.runAsync(() -> {
            try {
                tcpControlServer.start();
                boolean mongoOk = mongoManager.connect();
                eventBus.publish(new AppEvent.NodeStatusEvent(
                        true,
                        "P2P Node ready on :" + config.getControlPort(),
                        mongoOk
                ));
            } catch (Exception e) {
                log.error("Failed to start P2P node", e);
                eventBus.publish(new AppEvent.NodeStatusEvent(false, "Node start error: " + e.getMessage(), false));
            }
        });
    }

    @Override
    public CompletableFuture<Void> stopNode() {
        return CompletableFuture.runAsync(() -> {
            tcpControlServer.stop();
            mongoManager.close();
            eventBus.publish(new AppEvent.NodeStatusEvent(false, "P2P Node stopped", false));
        });
    }

    @Override
    public PeerInfo getLocalPeer() {
        return localPeer;
    }

    @Override
    public CompletableFuture<PeerInfo> connectManually(String host, int controlPort) {
        return CompletableFuture.supplyAsync(() -> {
            // TODO [Backend]: Open TCP connection, exchange HELLO / HELLO_ACK, verify peerId
            PeerInfo peer = new PeerInfo(
                    "peer-" + host + ":" + controlPort,
                    host + ":" + controlPort,
                    host,
                    controlPort,
                    controlPort + 1,
                    PeerInfo.PeerStatus.ONLINE,
                    1L,
                    Instant.now()
            );
            eventBus.publish(new AppEvent.PeerDiscoveredEvent(peer));
            return peer;
        });
    }

    @Override
    public boolean isRunning() {
        return tcpControlServer.isRunning();
    }
}
