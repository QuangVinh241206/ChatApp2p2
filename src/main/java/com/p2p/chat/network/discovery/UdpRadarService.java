package com.p2p.chat.network.discovery;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.NetworkUtils;
import com.p2p.chat.network.protocol.DiscoveryPayload;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolCodec;
import com.p2p.chat.network.protocol.ProtocolException;
import com.p2p.chat.network.protocol.ProtocolFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local Radar: zero-configuration discovery of peers on the same LAN over UDP broadcast.
 *
 * <h2>Two sockets</h2>
 * <ul>
 *   <li><b>listen socket</b> bound to the shared discovery port (SO_REUSEADDR, so several app instances on one
 *       machine can coexist). It receives broadcast {@code DISCOVER_PING}s and answers each with a unicast
 *       {@code DISCOVER_PONG}.</li>
 *   <li><b>probe socket</b> bound to a private ephemeral port. It sends our PINGs, so PONG replies come back to a
 *       port that belongs only to this instance (unicast to a shared port would reach just one instance).</li>
 * </ul>
 *
 * <h2>Presence</h2>
 * A peer is "seen" whenever a PING or PONG from it arrives. RTT is measured from PONGs ({@code echoNanos}).
 * A peer not seen for {@code peerTimeoutMs} is expired. To keep UI churn low, a seen peer is re-published only
 * when its data changed, or at most every {@value #REPUBLISH_INTERVAL_MS} ms to refresh RTT / last-seen.
 */
public final class UdpRadarService implements AutoCloseable {

    /**
     * Receives radar presence changes. Called from radar threads.
     */
    public interface Listener {
        void onRadarPeerSeen(PeerInfo peer);

        void onRadarPeerExpired(PeerInfo peer);
    }

    static final long REPUBLISH_INTERVAL_MS = 10_000;
    private static final long BROADCAST_CACHE_MS = 30_000;
    private static final int MAX_DATAGRAM_BYTES = 2_048;

    private static final Logger log = LoggerFactory.getLogger(UdpRadarService.class);

    private final int discoveryPort;
    private final int beaconIntervalMs;
    private final int peerTimeoutMs;
    private final LocalIdentity identity;
    private final Listener listener;

    private final Map<String, Entry> peers = new ConcurrentHashMap<>();
    private final Set<InetSocketAddress> extraTargets = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile boolean broadcastEnabled = true;
    private volatile DatagramSocket listenSocket;
    private volatile DatagramSocket probeSocket;
    private volatile ExecutorService executor;
    private volatile Set<InetAddress> cachedBroadcasts = Set.of();
    private volatile long broadcastsCachedAt;

    private static final class Entry {
        volatile PeerInfo info;
        volatile long lastSeenMs;
        volatile long lastPublishedMs;
    }

    public UdpRadarService(int discoveryPort, int beaconIntervalMs, int peerTimeoutMs,
                           LocalIdentity identity, Listener listener) {
        if (discoveryPort < 1 || discoveryPort > 65_535) {
            throw new IllegalArgumentException("Invalid discovery port " + discoveryPort);
        }
        if (beaconIntervalMs <= 0 || peerTimeoutMs <= beaconIntervalMs) {
            throw new IllegalArgumentException("peerTimeoutMs must be greater than beaconIntervalMs (> 0)");
        }
        this.discoveryPort = discoveryPort;
        this.beaconIntervalMs = beaconIntervalMs;
        this.peerTimeoutMs = peerTimeoutMs;
        this.identity = Objects.requireNonNull(identity, "identity");
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Opens the sockets and starts listening + periodic beacons.
     *
     * @throws SocketException if the discovery port cannot be bound
     */
    public synchronized void start() throws SocketException {
        if (running.get()) {
            return;
        }
        DatagramSocket listen = null;
        DatagramSocket probe = null;
        try {
            listen = new DatagramSocket(null);
            listen.setReuseAddress(true);
            listen.setBroadcast(true);
            listen.bind(new InetSocketAddress(discoveryPort));

            probe = new DatagramSocket(0);
            probe.setBroadcast(true);
        } catch (SocketException e) {
            closeQuietly(listen);
            closeQuietly(probe);
            throw e;
        }

        listenSocket = listen;
        probeSocket = probe;
        executor = Executors.newVirtualThreadPerTaskExecutor();
        running.set(true);

        DatagramSocket finalListen = listen;
        DatagramSocket finalProbe = probe;
        executor.submit(() -> receiveLoop(finalListen));
        executor.submit(() -> receiveLoop(finalProbe));
        executor.submit(this::beaconLoop);
        log.info("Local Radar started (UDP {} , probe port {}, beacon {} ms, timeout {} ms)",
                discoveryPort, probe.getLocalPort(), beaconIntervalMs, peerTimeoutMs);
    }

    /**
     * Stops the radar. All currently known peers are reported as expired.
     */
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        closeQuietly(listenSocket);
        closeQuietly(probeSocket);
        executor.shutdownNow();
        for (String peerId : List.copyOf(peers.keySet())) {
            Entry entry = peers.remove(peerId);
            if (entry != null) {
                notifyExpired(entry.info);
            }
        }
        log.info("Local Radar stopped");
    }

    @Override
    public void close() {
        stop();
    }

    public boolean isRunning() {
        return running.get();
    }

    // ------------------------------------------------------------------ public API

    /**
     * Sends one PING round immediately (used by "Scan now").
     */
    public void probeNow() {
        if (running.get()) {
            sendProbe();
        }
    }

    public List<PeerInfo> getPeers() {
        return peers.values().stream().map(entry -> entry.info).toList();
    }

    /**
     * Disables LAN broadcast (tests, or networks where broadcast is blocked). Extra unicast targets still work.
     */
    public void setBroadcastEnabled(boolean enabled) {
        this.broadcastEnabled = enabled;
    }

    /**
     * Adds a unicast PING target, e.g. a peer in another subnet that broadcast cannot reach.
     */
    public void addProbeTarget(InetSocketAddress target) {
        extraTargets.add(Objects.requireNonNull(target, "target"));
    }

    public void removeProbeTarget(InetSocketAddress target) {
        extraTargets.remove(target);
    }

    public int getProbePort() {
        DatagramSocket socket = probeSocket;
        return socket == null ? -1 : socket.getLocalPort();
    }

    // ------------------------------------------------------------------ internals

    private void beaconLoop() {
        while (running.get()) {
            sendProbe();
            expireStalePeers();
            try {
                Thread.sleep(beaconIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void sendProbe() {
        DatagramSocket socket = probeSocket;
        if (socket == null || socket.isClosed()) {
            return;
        }
        byte[] data = ProtocolFrame.of(PacketType.DISCOVER_PING, localPayload(System.nanoTime())).toBytes();
        for (InetSocketAddress target : resolveTargets()) {
            try {
                socket.send(new DatagramPacket(data, data.length, target));
            } catch (IOException e) {
                log.debug("Radar PING to {} failed: {}", target, e.getMessage());
            }
        }
    }

    private Set<InetSocketAddress> resolveTargets() {
        Set<InetSocketAddress> targets = new LinkedHashSet<>(extraTargets);
        if (broadcastEnabled) {
            for (InetAddress address : broadcastAddresses()) {
                targets.add(new InetSocketAddress(address, discoveryPort));
            }
        }
        return targets;
    }

    private Set<InetAddress> broadcastAddresses() {
        long now = System.currentTimeMillis();
        if (now - broadcastsCachedAt > BROADCAST_CACHE_MS || cachedBroadcasts.isEmpty()) {
            cachedBroadcasts = NetworkUtils.findBroadcastAddresses();
            broadcastsCachedAt = now;
        }
        return cachedBroadcasts;
    }

    private void receiveLoop(DatagramSocket socket) {
        byte[] buffer = new byte[MAX_DATAGRAM_BYTES];
        while (running.get() && !socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                handleDatagram(socket, packet);
            } catch (ProtocolException e) {
                log.debug("Ignoring invalid radar datagram from {}: {}", packet.getSocketAddress(), e.getMessage());
            } catch (IOException e) {
                if (running.get() && !socket.isClosed()) {
                    log.debug("Radar receive error: {}", e.getMessage());
                }
            }
        }
    }

    private void handleDatagram(DatagramSocket socket, DatagramPacket packet) throws IOException {
        ProtocolFrame frame = ProtocolCodec.decode(packet.getData(), packet.getOffset(), packet.getLength());
        if (frame.type() != PacketType.DISCOVER_PING && frame.type() != PacketType.DISCOVER_PONG) {
            return;
        }
        DiscoveryPayload payload = frame.header(DiscoveryPayload.class);
        if (payload == null || payload.peerId() == null || payload.peerId().isBlank()
                || payload.peerId().equals(identity.peerId())
                || payload.protocolVersion() != ProtocolCodec.PROTOCOL_VERSION) {
            return; // our own echo, garbage, or an incompatible version
        }

        String senderIp = packet.getAddress().getHostAddress();
        if (frame.type() == PacketType.DISCOVER_PING) {
            sendPong(socket, packet.getSocketAddress(), payload.echoNanos());
            upsertPeer(payload, senderIp, null);
        } else {
            long rttMs = (System.nanoTime() - payload.echoNanos()) / 1_000_000L;
            upsertPeer(payload, senderIp, rttMs >= 0 && rttMs <= peerTimeoutMs ? rttMs : null);
        }
    }

    private void sendPong(DatagramSocket socket, SocketAddress replyTo, long echoNanos) {
        byte[] data = ProtocolFrame.of(PacketType.DISCOVER_PONG, localPayload(echoNanos)).toBytes();
        try {
            socket.send(new DatagramPacket(data, data.length, replyTo));
        } catch (IOException e) {
            log.debug("Radar PONG to {} failed: {}", replyTo, e.getMessage());
        }
    }

    private void upsertPeer(DiscoveryPayload payload, String ip, Long measuredRttMs) {
        long now = System.currentTimeMillis();
        boolean[] publish = {false};

        Entry entry = peers.compute(payload.peerId(), (id, existing) -> {
            Entry target = existing != null ? existing : new Entry();
            long previousRtt = existing != null ? existing.info.rttLatencyMs() : -1L;
            long rtt = measuredRttMs != null ? measuredRttMs : previousRtt;

            PeerInfo info = new PeerInfo(payload.peerId(), payload.displayName(), ip,
                    payload.controlPort(), payload.transferPort(), PeerInfo.PeerStatus.ONLINE,
                    rtt, Instant.ofEpochMilli(now));

            boolean changed = existing == null
                    || metadataChanged(existing.info, info)
                    || (previousRtt < 0 && rtt >= 0);
            if (changed || now - target.lastPublishedMs >= REPUBLISH_INTERVAL_MS) {
                target.lastPublishedMs = now;
                publish[0] = true;
            }
            target.info = info;
            target.lastSeenMs = now;
            return target;
        });

        if (publish[0]) {
            notifySeen(entry.info);
        }
    }

    private void expireStalePeers() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Entry> item : peers.entrySet()) {
            Entry entry = item.getValue();
            if (now - entry.lastSeenMs > peerTimeoutMs && peers.remove(item.getKey(), entry)) {
                log.info("Radar peer expired: {} ({})", entry.info.displayName(), entry.info.ipAddress());
                notifyExpired(entry.info);
            }
        }
    }

    private DiscoveryPayload localPayload(long echoNanos) {
        PeerInfo me = identity.get();
        return new DiscoveryPayload(me.peerId(), me.displayName(), me.controlPort(), me.transferPort(),
                ProtocolCodec.PROTOCOL_VERSION, echoNanos);
    }

    private static boolean metadataChanged(PeerInfo before, PeerInfo after) {
        return !Objects.equals(before.displayName(), after.displayName())
                || !Objects.equals(before.ipAddress(), after.ipAddress())
                || before.controlPort() != after.controlPort()
                || before.transferPort() != after.transferPort();
    }

    private void notifySeen(PeerInfo peer) {
        try {
            listener.onRadarPeerSeen(peer);
        } catch (RuntimeException e) {
            log.warn("Radar listener onRadarPeerSeen failed", e);
        }
    }

    private void notifyExpired(PeerInfo peer) {
        PeerInfo offline = new PeerInfo(peer.peerId(), peer.displayName(), peer.ipAddress(), peer.controlPort(),
                peer.transferPort(), PeerInfo.PeerStatus.OFFLINE, peer.rttLatencyMs(), peer.lastSeenAt());
        try {
            listener.onRadarPeerExpired(offline);
        } catch (RuntimeException e) {
            log.warn("Radar listener onRadarPeerExpired failed", e);
        }
    }

    private static void closeQuietly(DatagramSocket socket) {
        if (socket != null) {
            socket.close();
        }
    }
}
