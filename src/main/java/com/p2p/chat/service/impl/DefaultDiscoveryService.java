package com.p2p.chat.service.impl;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.discovery.UdpRadarService;
import com.p2p.chat.service.DiscoveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.UncheckedIOException;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Local Radar service backed by {@link UdpRadarService}; the peer list comes from {@link PeerDirectory}
 * (radar-discovered peers + peers with an open TCP session).
 */
public final class DefaultDiscoveryService implements DiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(DefaultDiscoveryService.class);
    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("radar-scan").start(task);

    private static final int SCAN_BURST_COUNT = 3;
    private static final long SCAN_BURST_GAP_MS = 150;
    private static final long SCAN_COLLECT_MS = 600;

    private final UdpRadarService radarService;
    private final PeerDirectory peerDirectory;

    public DefaultDiscoveryService(UdpRadarService radarService, PeerDirectory peerDirectory) {
        this.radarService = radarService;
        this.peerDirectory = peerDirectory;
    }

    @Override
    public void startRadar() {
        try {
            radarService.start();
        } catch (SocketException e) {
            log.error("Cannot start Local Radar: {}", e.getMessage());
            throw new UncheckedIOException("Cannot start Local Radar: " + e.getMessage(), e);
        }
    }

    @Override
    public void stopRadar() {
        radarService.stop();
    }

    /**
     * Sends a short burst of PINGs and returns the peer list after ~1 second.
     * Peers found during the scan are also pushed live as {@code PeerDiscoveredEvent}.
     */
    @Override
    public CompletableFuture<List<PeerInfo>> scanNow() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                for (int i = 0; i < SCAN_BURST_COUNT; i++) {
                    radarService.probeNow();
                    Thread.sleep(SCAN_BURST_GAP_MS);
                }
                Thread.sleep(SCAN_COLLECT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return peerDirectory.list();
        }, VIRTUAL);
    }

    @Override
    public List<PeerInfo> getDiscoveredPeers() {
        return peerDirectory.list();
    }
}
