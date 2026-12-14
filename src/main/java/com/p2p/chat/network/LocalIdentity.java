package com.p2p.chat.network;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.model.PeerInfo;

import java.net.InetAddress;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Identity of the local node, shared by the TCP layer (HELLO) and the Local Radar (PING/PONG).
 * <p>
 * Ports are updated after the TCP server binds, so advertising always reflects the real listening port
 * (important when port 0 / ephemeral ports are used in tests).
 */
public final class LocalIdentity {

    private final String peerId;
    private volatile PeerInfo current;

    public LocalIdentity(String peerId, String displayName, String ipAddress, int controlPort, int transferPort) {
        this.peerId = Objects.requireNonNull(peerId, "peerId must not be null");
        this.current = new PeerInfo(peerId, displayName, ipAddress, controlPort, transferPort,
                PeerInfo.PeerStatus.ONLINE, 0L, Instant.now());
    }

    /**
     * Builds the identity from configuration. Set {@code P2P_PEER_ID} / {@code p2p.peer.id} for a stable id;
     * otherwise a random id is generated per run (so 2 instances on one machine never collide).
     */
    public static LocalIdentity fromConfig(AppConfig config) {
        String configuredId = config.getString("p2p.peer.id", "P2P_PEER_ID", "");
        String id = configuredId.isBlank()
                ? UUID.randomUUID().toString().replace("-", "").substring(0, 12)
                : configuredId;
        String ip = NetworkUtils.findBestLocalIPv4()
                .map(InetAddress::getHostAddress)
                .orElse("127.0.0.1");
        return new LocalIdentity(id, config.getDisplayName(), ip, config.getControlPort(), config.getTransferPort());
    }

    public String peerId() {
        return peerId;
    }

    public PeerInfo get() {
        return current;
    }

    public synchronized void updateBoundPorts(int controlPort, int transferPort) {
        PeerInfo old = current;
        current = new PeerInfo(old.peerId(), old.displayName(), old.ipAddress(), controlPort, transferPort,
                old.status(), old.rttLatencyMs(), Instant.now());
    }
}
