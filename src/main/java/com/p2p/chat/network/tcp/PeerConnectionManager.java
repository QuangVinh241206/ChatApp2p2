package com.p2p.chat.network.tcp;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.protocol.HelloPayload;
import com.p2p.chat.network.protocol.HelloRejectPayload;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolCodec;
import com.p2p.chat.network.protocol.ProtocolException;
import com.p2p.chat.network.protocol.ProtocolFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Owns all TCP sessions with remote peers (the "connection pool").
 *
 * <h2>Handshake</h2>
 * <pre>
 *  initiator                         acceptor
 *     |--- HELLO {id,name,ports,v} ---->|   validate (not self, same protocol version)
 *     |<-- HELLO_ACK {id,name,...} -----|   or HELLO_REJECT {reason} + close
 *     |====== session registered =======|
 *     |<---------- HEARTBEAT ---------->|   every heartbeatMs; silence for 3x heartbeatMs => dead peer
 *     |----------- BYE ---------------->|   graceful close
 * </pre>
 *
 * <h2>Duplicate connections</h2>
 * Exactly one session per peer is kept. When two peers dial each other at the same time, both sides keep the
 * session initiated by the peer with the lexicographically smaller peerId, so they always agree. A newer session
 * from the same initiator replaces the old one (the old one is assumed stale after a reconnect).
 *
 * <h2>Threading</h2>
 * Every session has one reader running on a Java 22 virtual thread. Frames other than session-control frames are
 * dispatched to the {@link FrameHandler} registered for their {@link PacketType}.
 */
public final class PeerConnectionManager implements AutoCloseable {

    /**
     * Notified when a peer session becomes available / goes away. Called from network threads.
     */
    public interface Listener {
        void onPeerConnected(PeerInfo peer);

        void onPeerDisconnected(PeerInfo peer);
    }

    public static final int DEFAULT_HEARTBEAT_INTERVAL_MS = 5_000;
    public static final int DEFAULT_HANDSHAKE_TIMEOUT_MS = 5_000;
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int MISSED_HEARTBEATS_BEFORE_DEAD = 3;
    private static final String APP_VERSION = "1.0.0";

    private static final Logger log = LoggerFactory.getLogger(PeerConnectionManager.class);

    private final LocalIdentity identity;
    private final Listener listener;
    private final int heartbeatIntervalMs;
    private final int handshakeTimeoutMs;

    private final Map<String, PeerConnection> sessions = new ConcurrentHashMap<>();
    private final Set<PeerConnection> openSockets = ConcurrentHashMap.newKeySet();
    private final Map<PacketType, FrameHandler> handlers = new ConcurrentHashMap<>();
    private final ReentrantLock registryLock = new ReentrantLock();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ExecutorService ioExecutor;
    private volatile ScheduledExecutorService heartbeatScheduler;

    public PeerConnectionManager(LocalIdentity identity, Listener listener) {
        this(identity, listener, DEFAULT_HEARTBEAT_INTERVAL_MS, DEFAULT_HANDSHAKE_TIMEOUT_MS);
    }

    public PeerConnectionManager(LocalIdentity identity, Listener listener, int heartbeatIntervalMs, int handshakeTimeoutMs) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.listener = Objects.requireNonNull(listener, "listener");
        if (heartbeatIntervalMs <= 0 || handshakeTimeoutMs <= 0) {
            throw new IllegalArgumentException("Intervals must be positive");
        }
        this.heartbeatIntervalMs = heartbeatIntervalMs;
        this.handshakeTimeoutMs = handshakeTimeoutMs;
    }

    // ------------------------------------------------------------------ lifecycle

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        ioExecutor = Executors.newVirtualThreadPerTaskExecutor();
        heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("p2p-heartbeat").factory());
        heartbeatScheduler.scheduleAtFixedRate(this::sendHeartbeats,
                heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
        log.info("Peer connection manager started (heartbeat {} ms)", heartbeatIntervalMs);
    }

    /**
     * Sends BYE to every connected peer and closes all sockets. Can be started again afterwards.
     */
    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        for (PeerConnection connection : sessions.values()) {
            sendQuietly(connection, ProtocolFrame.of(PacketType.BYE));
        }
        for (PeerConnection connection : List.copyOf(openSockets)) {
            cleanup(connection);
        }
        ScheduledExecutorService scheduler = heartbeatScheduler;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        ExecutorService executor = ioExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
        log.info("Peer connection manager stopped");
    }

    public boolean isRunning() {
        return running.get();
    }

    // ------------------------------------------------------------------ public API

    /**
     * Binds a handler for an application packet type (chat, file, group...). Replaces any previous handler.
     */
    public void registerHandler(PacketType type, FrameHandler handler) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(handler, "handler");
        if (type.isSessionControl()) {
            throw new IllegalArgumentException(type + " is handled internally by the network layer");
        }
        handlers.put(type, handler);
    }

    public void unregisterHandler(PacketType type) {
        handlers.remove(type);
    }

    /**
     * Opens a session to {@code host:controlPort} and performs the handshake. Blocking: call from a virtual thread.
     *
     * @return the remote peer as described by its HELLO_ACK
     * @throws IOException if the peer is unreachable, rejects us, or answers with invalid data
     */
    public PeerInfo connect(String host, int controlPort) throws IOException {
        ensureRunning();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (controlPort < 1 || controlPort > 65_535) {
            throw new IllegalArgumentException("Invalid port " + controlPort);
        }

        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host.trim(), controlPort), CONNECT_TIMEOUT_MS);
        } catch (IOException e) {
            closeQuietly(socket);
            throw new ConnectException("Cannot reach peer " + host + ":" + controlPort + " (" + e.getMessage() + ")");
        }

        PeerConnection connection;
        try {
            connection = new PeerConnection(socket, PeerConnection.Direction.OUTBOUND);
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
        openSockets.add(connection);

        boolean handedOff = false;
        try {
            connection.setReadTimeout(handshakeTimeoutMs);
            connection.send(ProtocolFrame.of(PacketType.HELLO, localHello()));

            ProtocolFrame reply = readHandshakeFrame(connection);
            if (reply.type() == PacketType.HELLO_REJECT) {
                HelloRejectPayload reject = reply.header(HelloRejectPayload.class);
                throw new ConnectException("Peer " + host + ":" + controlPort + " rejected handshake: " + reject.reason());
            }
            if (reply.type() != PacketType.HELLO_ACK) {
                throw new ProtocolException("Expected HELLO_ACK but received " + reply.type());
            }
            HelloPayload ack = reply.header(HelloPayload.class);
            String problem = validateHello(ack);
            if (problem != null) {
                throw new ProtocolException("Invalid HELLO_ACK: " + problem);
            }

            PeerInfo remote = toPeerInfo(ack, socket.getInetAddress());
            connection.setRemotePeer(remote);

            if (!register(connection)) {
                // An equivalent session already exists and wins the tie-break: reuse it.
                PeerConnection existing = sessions.get(remote.peerId());
                return existing != null ? existing.remotePeer() : remote;
            }
            handedOff = true;
            submitIo(() -> runSession(connection));
            log.info("Connected to peer {}", connection.describe());
            return remote;
        } finally {
            if (!handedOff) {
                cleanup(connection);
            }
        }
    }

    /**
     * Returns the existing session to the peer or opens a new one. Blocking: call from a virtual thread.
     */
    public PeerConnection getOrConnect(PeerInfo peer) throws IOException {
        Optional<PeerConnection> existing = getConnection(peer.peerId());
        if (existing.isPresent()) {
            return existing.get();
        }
        PeerInfo remote = connect(peer.ipAddress(), peer.controlPort());
        return getConnection(remote.peerId())
                .orElseThrow(() -> new SocketException("Session to " + peer.peerId() + " closed right after handshake"));
    }

    public Optional<PeerConnection> getConnection(String peerId) {
        if (peerId == null) {
            return Optional.empty();
        }
        PeerConnection connection = sessions.get(peerId);
        return connection != null && connection.isOpen() ? Optional.of(connection) : Optional.empty();
    }

    public boolean isConnected(String peerId) {
        return getConnection(peerId).isPresent();
    }

    public List<PeerInfo> getConnectedPeers() {
        return sessions.values().stream()
                .filter(PeerConnection::isOpen)
                .map(PeerConnection::remotePeer)
                .toList();
    }

    /**
     * Sends a frame to a connected peer.
     *
     * @throws SocketException if there is no open session with that peer
     */
    public void send(String peerId, ProtocolFrame frame) throws IOException {
        PeerConnection connection = getConnection(peerId)
                .orElseThrow(() -> new SocketException("Not connected to peer " + peerId));
        try {
            connection.send(frame);
        } catch (IOException e) {
            cleanup(connection);
            throw e;
        }
    }

    /**
     * Sends a frame to every connected peer. Returns how many peers received it.
     */
    public int broadcast(ProtocolFrame frame) {
        int delivered = 0;
        for (PeerConnection connection : sessions.values()) {
            try {
                connection.send(frame);
                delivered++;
            } catch (IOException e) {
                log.debug("Broadcast to {} failed: {}", connection.describe(), e.getMessage());
                cleanup(connection);
            }
        }
        return delivered;
    }

    /**
     * Gracefully closes the session with a peer (sends BYE first).
     */
    public void disconnect(String peerId) {
        PeerConnection connection = sessions.get(peerId);
        if (connection != null) {
            sendQuietly(connection, ProtocolFrame.of(PacketType.BYE));
            cleanup(connection);
        }
    }

    // ------------------------------------------------------------------ inbound side

    /**
     * Serves one accepted socket: handshake then read loop. Blocks for the whole session lifetime,
     * so the caller ({@link TcpControlServer}) runs it on its own virtual thread.
     */
    public void handleIncoming(Socket socket) {
        if (!running.get()) {
            closeQuietly(socket);
            return;
        }
        PeerConnection connection;
        try {
            connection = new PeerConnection(socket, PeerConnection.Direction.INBOUND);
        } catch (IOException e) {
            closeQuietly(socket);
            return;
        }
        openSockets.add(connection);

        try {
            connection.setReadTimeout(handshakeTimeoutMs);
            ProtocolFrame first = readHandshakeFrame(connection);
            if (first.type() != PacketType.HELLO) {
                reject(connection, "Expected HELLO but received " + first.type());
                return;
            }
            HelloPayload hello = first.header(HelloPayload.class);
            String problem = validateHello(hello);
            if (problem != null) {
                reject(connection, problem);
                return;
            }

            connection.setRemotePeer(toPeerInfo(hello, socket.getInetAddress()));
            connection.send(ProtocolFrame.of(PacketType.HELLO_ACK, localHello()));

            if (register(connection)) {
                log.info("Accepted peer {}", connection.describe());
                readLoop(connection);
            }
        } catch (IOException e) {
            logSessionEnd(connection, e);
        } finally {
            cleanup(connection);
        }
    }

    // ------------------------------------------------------------------ internals

    private void runSession(PeerConnection connection) {
        try {
            readLoop(connection);
        } catch (IOException e) {
            logSessionEnd(connection, e);
        } finally {
            cleanup(connection);
        }
    }

    private void readLoop(PeerConnection connection) throws IOException {
        connection.setReadTimeout(heartbeatIntervalMs * MISSED_HEARTBEATS_BEFORE_DEAD);
        while (running.get() && connection.isOpen()) {
            ProtocolFrame frame = connection.read();
            switch (frame.type()) {
                case HEARTBEAT -> {
                    // lastReceivedAt already refreshed by read()
                }
                case BYE -> {
                    log.info("Peer {} said BYE", connection.describe());
                    return;
                }
                case HELLO, HELLO_ACK, HELLO_REJECT, DISCOVER_PING, DISCOVER_PONG ->
                        log.debug("Ignoring unexpected {} from {}", frame.type(), connection.describe());
                default -> dispatch(connection, frame);
            }
        }
    }

    private void dispatch(PeerConnection connection, ProtocolFrame frame) {
        FrameHandler handler = handlers.get(frame.type());
        if (handler == null) {
            log.debug("No handler for {} from {}", frame.type(), connection.describe());
            return;
        }
        try {
            handler.handle(connection, frame);
        } catch (Exception e) {
            log.warn("Handler for {} failed (peer {}): {}", frame.type(), connection.describe(), e.toString());
        }
    }

    private ProtocolFrame readHandshakeFrame(PeerConnection connection) throws IOException {
        try {
            return connection.read();
        } catch (SocketTimeoutException e) {
            throw new SocketTimeoutException("Handshake timed out after " + handshakeTimeoutMs + " ms");
        }
    }

    /**
     * Adds a handshaken session to the pool, applying the duplicate-connection rule.
     *
     * @return true if this connection is now the active session for the peer
     */
    private boolean register(PeerConnection candidate) {
        PeerInfo remote = candidate.remotePeer();
        String peerId = remote.peerId();
        PeerConnection toClose;
        boolean accepted;

        registryLock.lock();
        try {
            if (!running.get()) {
                toClose = candidate;
                accepted = false;
            } else {
                PeerConnection existing = sessions.get(peerId);
                if (existing == null || !existing.isOpen() || shouldReplace(existing, candidate)) {
                    sessions.put(peerId, candidate);
                    toClose = existing;
                    accepted = true;
                } else {
                    toClose = candidate;
                    accepted = false;
                }
            }
        } finally {
            registryLock.unlock();
        }

        if (toClose != null) {
            log.debug("Closing duplicate session {}", toClose.describe());
            toClose.close();
        }
        if (accepted) {
            notifyConnected(remote);
        }
        return accepted;
    }

    private boolean shouldReplace(PeerConnection existing, PeerConnection candidate) {
        String existingInitiator = initiatorId(existing);
        String candidateInitiator = initiatorId(candidate);
        if (existingInitiator.equals(candidateInitiator)) {
            return true; // reconnect from the same side: the newer session wins
        }
        return candidateInitiator.compareTo(existingInitiator) < 0;
    }

    private String initiatorId(PeerConnection connection) {
        return connection.direction() == PeerConnection.Direction.OUTBOUND ? identity.peerId() : connection.peerId();
    }

    /**
     * Closes the socket and, if it was the active session for its peer, removes it and fires the disconnect event.
     */
    private void cleanup(PeerConnection connection) {
        openSockets.remove(connection);
        connection.close();
        String peerId = connection.peerId();
        if (peerId != null && sessions.remove(peerId, connection)) {
            log.info("Disconnected from peer {}", connection.describe());
            notifyDisconnected(connection.remotePeer());
        }
    }

    private void sendHeartbeats() {
        ProtocolFrame heartbeat = ProtocolFrame.of(PacketType.HEARTBEAT);
        for (PeerConnection connection : sessions.values()) {
            submitIo(() -> {
                try {
                    connection.send(heartbeat);
                } catch (IOException e) {
                    log.debug("Heartbeat to {} failed: {}", connection.describe(), e.getMessage());
                    cleanup(connection);
                }
            });
        }
    }

    private void reject(PeerConnection connection, String reason) {
        log.info("Rejecting handshake from {}: {}", connection.remoteAddress(), reason);
        sendQuietly(connection, ProtocolFrame.of(PacketType.HELLO_REJECT, new HelloRejectPayload(reason)));
    }

    private String validateHello(HelloPayload hello) {
        if (hello == null || hello.peerId() == null || hello.peerId().isBlank()) {
            return "Missing peerId";
        }
        if (hello.peerId().equals(identity.peerId())) {
            return "Self connection is not allowed";
        }
        if (hello.protocolVersion() != ProtocolCodec.PROTOCOL_VERSION) {
            return "Unsupported protocol version " + hello.protocolVersion()
                    + " (expected " + ProtocolCodec.PROTOCOL_VERSION + ")";
        }
        if (hello.controlPort() < 0 || hello.controlPort() > 65_535) {
            return "Invalid control port " + hello.controlPort();
        }
        return null;
    }

    private HelloPayload localHello() {
        PeerInfo me = identity.get();
        return new HelloPayload(me.peerId(), me.displayName(), me.controlPort(), me.transferPort(),
                ProtocolCodec.PROTOCOL_VERSION, APP_VERSION);
    }

    private static PeerInfo toPeerInfo(HelloPayload hello, InetAddress address) {
        return new PeerInfo(hello.peerId(), hello.displayName(), address.getHostAddress(),
                hello.controlPort(), hello.transferPort(), PeerInfo.PeerStatus.ONLINE, -1L, Instant.now());
    }

    private void submitIo(Runnable task) {
        ExecutorService executor = ioExecutor;
        if (executor == null) {
            return;
        }
        try {
            executor.submit(task);
        } catch (RejectedExecutionException e) {
            log.debug("I/O executor already stopped");
        }
    }

    private void ensureRunning() throws SocketException {
        if (!running.get()) {
            throw new SocketException("Peer connection manager is not running");
        }
    }

    private void notifyConnected(PeerInfo peer) {
        try {
            listener.onPeerConnected(peer);
        } catch (RuntimeException e) {
            log.warn("Listener onPeerConnected failed", e);
        }
    }

    private void notifyDisconnected(PeerInfo peer) {
        try {
            listener.onPeerDisconnected(peer);
        } catch (RuntimeException e) {
            log.warn("Listener onPeerDisconnected failed", e);
        }
    }

    private void logSessionEnd(PeerConnection connection, IOException e) {
        if (!running.get() || !connection.isOpen() || e instanceof EOFException) {
            log.debug("Session {} ended: {}", connection.describe(), e.toString());
        } else if (e instanceof SocketTimeoutException) {
            log.info("Peer {} timed out (no data for {} ms)", connection.describe(),
                    heartbeatIntervalMs * MISSED_HEARTBEATS_BEFORE_DEAD);
        } else {
            log.info("Session {} closed: {}", connection.describe(), e.getMessage());
        }
    }

    private static void sendQuietly(PeerConnection connection, ProtocolFrame frame) {
        try {
            connection.send(frame);
        } catch (IOException ignored) {
            // best effort
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // closing anyway
        }
    }
}
