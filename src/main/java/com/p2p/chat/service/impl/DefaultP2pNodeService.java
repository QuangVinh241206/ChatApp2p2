package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.network.tcp.TcpControlServer;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.storage.MongoConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Local P2P node lifecycle: TCP control server + peer session pool + MongoDB connection.
 * <p>
 * Peer appear/disappear events are not published here: they come from {@code PeerDirectory}, which merges
 * Local Radar presence with TCP sessions.
 */
public final class DefaultP2pNodeService implements P2pNodeService {

    private static final Logger log = LoggerFactory.getLogger(DefaultP2pNodeService.class);
    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("p2p-node-task").start(task);

    private final AppConfig config;
    private final AppEventBus eventBus;
    private final LocalIdentity identity;
    private final TcpControlServer tcpControlServer;
    private final PeerConnectionManager connectionManager;
    private final MongoConnectionManager mongoManager;

    public DefaultP2pNodeService(
            AppConfig config,
            AppEventBus eventBus,
            LocalIdentity identity,
            TcpControlServer tcpControlServer,
            PeerConnectionManager connectionManager,
            MongoConnectionManager mongoManager
    ) {
        this.config = config;
        this.eventBus = eventBus;
        this.identity = identity;
        this.tcpControlServer = tcpControlServer;
        this.connectionManager = connectionManager;
        this.mongoManager = mongoManager;
    }

    @Override
    public CompletableFuture<Void> startNode() {
        return CompletableFuture.runAsync(() -> {
            try {
                connectionManager.start();
                int boundPort = tcpControlServer.start();
                identity.updateBoundPorts(boundPort, config.getTransferPort());

                boolean mongoOk = mongoManager.connect();
                PeerInfo me = identity.get();
                log.info("P2P node '{}' ({}) ready at {}:{}", me.displayName(), me.peerId(), me.ipAddress(), boundPort);
                eventBus.publish(new AppEvent.NodeStatusEvent(
                        true, "P2P Node ready on " + me.ipAddress() + ":" + boundPort, mongoOk));
            } catch (Exception e) {
                log.error("Failed to start P2P node: {}", e.getMessage());
                connectionManager.close();
                eventBus.publish(new AppEvent.NodeStatusEvent(false, "Node start error: " + e.getMessage(), false));
            }
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> stopNode() {
        return CompletableFuture.runAsync(() -> {
            connectionManager.close();
            tcpControlServer.stop();
            mongoManager.close();
            eventBus.publish(new AppEvent.NodeStatusEvent(false, "P2P Node stopped", false));
        }, VIRTUAL);
    }

    @Override
    public PeerInfo getLocalPeer() {
        return identity.get();
    }

    /**
     * Connects to a peer by IP/host and control port (works outside the LAN / when broadcast is blocked).
     * The future fails with the cause (e.g. {@code ConnectException}) if the peer is unreachable or rejects us.
     */
    @Override
    public CompletableFuture<PeerInfo> connectManually(String host, int controlPort) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return connectionManager.connect(host, controlPort);
            } catch (IOException e) {
                log.warn("Manual connect to {}:{} failed: {}", host, controlPort, e.getMessage());
                throw new CompletionException(e);
            }
        }, VIRTUAL);
    }

    @Override
    public boolean isRunning() {
        return tcpControlServer.isRunning();
    }
}
