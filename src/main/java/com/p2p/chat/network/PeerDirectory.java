package com.p2p.chat.network;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.discovery.UdpRadarService;
import com.p2p.chat.network.tcp.PeerConnectionManager;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Single source of truth for "which peers are available", merging two presence signals:
 * <ul>
 *   <li>seen by the UDP Local Radar (same LAN), and</li>
 *   <li>an open TCP session (e.g. a peer added manually by IP:port, possibly outside the LAN).</li>
 * </ul>
 * A peer is present while at least one signal is active. {@code onUpsert} fires when a peer appears or its data
 * changes; {@code onRemoved} fires when both signals are gone. These map 1:1 to
 * {@code PeerDiscoveredEvent} / {@code PeerLostEvent} for the UI.
 */
public final class PeerDirectory implements UdpRadarService.Listener, PeerConnectionManager.Listener {

    private final Consumer<PeerInfo> onUpsert;
    private final Consumer<String> onRemoved;
    private final Map<String, Presence> presence = new ConcurrentHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();

    private static final class Presence {
        PeerInfo radarInfo;
        PeerInfo sessionInfo;

        boolean isEmpty() {
            return radarInfo == null && sessionInfo == null;
        }

        PeerInfo merged() {
            if (radarInfo == null) {
                return sessionInfo;
            }
            if (sessionInfo == null) {
                return radarInfo;
            }
            // Radar data is the freshest (RTT, last seen); the session confirms reachability.
            return new PeerInfo(radarInfo.peerId(), sessionInfo.displayName(), radarInfo.ipAddress(),
                    sessionInfo.controlPort(), sessionInfo.transferPort(), PeerInfo.PeerStatus.ONLINE,
                    radarInfo.rttLatencyMs(), radarInfo.lastSeenAt());
        }
    }

    public PeerDirectory(Consumer<PeerInfo> onUpsert, Consumer<String> onRemoved) {
        this.onUpsert = Objects.requireNonNull(onUpsert, "onUpsert");
        this.onRemoved = Objects.requireNonNull(onRemoved, "onRemoved");
    }

    // ------------------------------------------------------------------ radar signal

    @Override
    public void onRadarPeerSeen(PeerInfo peer) {
        update(peer.peerId(), p -> p.radarInfo = peer);
    }

    @Override
    public void onRadarPeerExpired(PeerInfo peer) {
        update(peer.peerId(), p -> p.radarInfo = null);
    }

    // ------------------------------------------------------------------ session signal

    @Override
    public void onPeerConnected(PeerInfo peer) {
        update(peer.peerId(), p -> p.sessionInfo = peer);
    }

    @Override
    public void onPeerDisconnected(PeerInfo peer) {
        update(peer.peerId(), p -> p.sessionInfo = null);
    }

    // ------------------------------------------------------------------ queries

    public List<PeerInfo> list() {
        lock.lock();
        try {
            return presence.values().stream()
                    .map(Presence::merged)
                    .sorted(Comparator.comparing(PeerInfo::displayName, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    public Optional<PeerInfo> find(String peerId) {
        lock.lock();
        try {
            Presence p = presence.get(peerId);
            return p == null ? Optional.empty() : Optional.of(p.merged());
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ internals

    private void update(String peerId, Consumer<Presence> mutation) {
        PeerInfo upserted = null;
        boolean removed = false;

        lock.lock();
        try {
            Presence p = presence.get(peerId);
            if (p == null) {
                p = new Presence();
            }
            boolean existedBefore = presence.containsKey(peerId);
            mutation.accept(p);
            if (p.isEmpty()) {
                if (existedBefore) {
                    presence.remove(peerId);
                    removed = true;
                }
            } else {
                presence.put(peerId, p);
                upserted = p.merged();
            }
        } finally {
            lock.unlock();
        }

        // Callbacks outside the lock so listeners can safely query the directory.
        if (removed) {
            onRemoved.accept(peerId);
        } else if (upserted != null) {
            onUpsert.accept(upserted);
        }
    }
}
