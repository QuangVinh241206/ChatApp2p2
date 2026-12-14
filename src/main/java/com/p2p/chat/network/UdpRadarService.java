package com.p2p.chat.network;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.model.PeerInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.DatagramSocket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UDP Broadcast / Multicast Local Radar engine for discovering peers on the same LAN.
 * TODO [Backend]: Implement DatagramSocket listener + periodic DISCOVER_PING broadcaster on virtual threads.
 */
public final class UdpRadarService {

    private static final Logger log = LoggerFactory.getLogger(UdpRadarService.class);

    private final AppConfig config;
    private final Map<String, PeerInfo> discoveredPeers = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private DatagramSocket socket;

    public UdpRadarService(AppConfig config) {
        this.config = config;
    }

    public void start(PeerInfo localPeer) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        log.info("Local Radar UDP listener initialized on port {} for peer '{}'",
                config.getDiscoveryPort(), localPeer.displayName());
        // TODO [Backend]: Open DatagramSocket(config.getDiscoveryPort()) with SO_BROADCAST=true
        // and launch listener + heartbeat virtual threads.
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        log.info("Local Radar stopped.");
    }

    public List<PeerInfo> getPeers() {
        return List.copyOf(discoveredPeers.values());
    }

    public boolean isRunning() {
        return running.get();
    }
}
