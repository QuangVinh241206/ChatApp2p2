package com.p2p.chat.network.tcp;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolFrame;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeerConnectionManagerTest {

    private static final int HEARTBEAT_MS = 400;
    private static final int HANDSHAKE_MS = 2_000;

    private final List<Node> nodes = new ArrayList<>();

    private static final class RecordingListener implements PeerConnectionManager.Listener {
        final BlockingQueue<PeerInfo> connected = new LinkedBlockingQueue<>();
        final BlockingQueue<PeerInfo> disconnected = new LinkedBlockingQueue<>();

        @Override
        public void onPeerConnected(PeerInfo peer) {
            connected.add(peer);
        }

        @Override
        public void onPeerDisconnected(PeerInfo peer) {
            disconnected.add(peer);
        }
    }

    private record Node(LocalIdentity identity, PeerConnectionManager manager, TcpControlServer server,
                        RecordingListener listener, int port) {
        String id() {
            return identity.peerId();
        }
    }

    private Node startNode(String peerId, String name) throws IOException {
        LocalIdentity identity = new LocalIdentity(peerId, name, "127.0.0.1", 0, 0);
        RecordingListener listener = new RecordingListener();
        PeerConnectionManager manager = new PeerConnectionManager(identity, listener, HEARTBEAT_MS, HANDSHAKE_MS);
        manager.start();
        TcpControlServer server = new TcpControlServer(0, manager);
        int port = server.start();
        identity.updateBoundPorts(port, port + 1);
        Node node = new Node(identity, manager, server, listener, port);
        nodes.add(node);
        return node;
    }

    @AfterEach
    void tearDown() {
        for (Node node : nodes) {
            node.manager().close();
            node.server().stop();
        }
    }

    @Test
    void handshakeRegistersSessionOnBothSides() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node bob = startNode("bob-id", "Bob");

        PeerInfo remote = alice.manager().connect("127.0.0.1", bob.port());

        assertEquals("bob-id", remote.peerId());
        assertEquals("Bob", remote.displayName());
        assertEquals(bob.port(), remote.controlPort());

        PeerInfo seenByBob = bob.listener().connected.poll(2, TimeUnit.SECONDS);
        assertNotNull(seenByBob);
        assertEquals("alice-id", seenByBob.peerId());
        assertEquals(alice.port(), seenByBob.controlPort(), "advertised listening port, not the ephemeral source port");
        assertTrue(alice.manager().isConnected("bob-id"));
        assertTrue(bob.manager().isConnected("alice-id"));
    }

    @Test
    void applicationFramesAreDispatchedToRegisteredHandler() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node bob = startNode("bob-id", "Bob");

        BlockingQueue<String> senders = new LinkedBlockingQueue<>();
        BlockingQueue<ProtocolFrame> received = new LinkedBlockingQueue<>();
        bob.manager().registerHandler(PacketType.CHAT_TEXT, (from, frame) -> {
            senders.add(from.peerId());
            received.add(frame);
        });

        alice.manager().connect("127.0.0.1", bob.port());
        byte[] payload = {9, 8, 7};
        alice.manager().send("bob-id", ProtocolFrame.of(PacketType.CHAT_TEXT, Map.of("text", "xin chào"), payload));

        ProtocolFrame frame = received.poll(2, TimeUnit.SECONDS);
        assertNotNull(frame);
        assertEquals("alice-id", senders.poll());
        assertTrue(frame.headerJson().contains("xin chào"));
        assertArrayEquals(payload, frame.binaryPayload());
    }

    @Test
    void heartbeatsKeepIdleSessionAlive() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node bob = startNode("bob-id", "Bob");
        alice.manager().connect("127.0.0.1", bob.port());

        Thread.sleep(HEARTBEAT_MS * 4L); // longer than the 3x heartbeat read timeout

        assertTrue(alice.manager().isConnected("bob-id"));
        assertTrue(bob.manager().isConnected("alice-id"));
        assertTrue(alice.listener().disconnected.isEmpty());
        assertTrue(bob.listener().disconnected.isEmpty());
    }

    @Test
    void gracefulDisconnectNotifiesRemotePeer() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node bob = startNode("bob-id", "Bob");
        alice.manager().connect("127.0.0.1", bob.port());
        assertNotNull(bob.listener().connected.poll(2, TimeUnit.SECONDS));

        alice.manager().disconnect("bob-id");

        PeerInfo lost = bob.listener().disconnected.poll(2, TimeUnit.SECONDS);
        assertNotNull(lost);
        assertEquals("alice-id", lost.peerId());
        assertEquals("bob-id", alice.listener().disconnected.poll(2, TimeUnit.SECONDS).peerId());
    }

    @Test
    void selfConnectionIsRejected() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        assertThrows(IOException.class, () -> alice.manager().connect("127.0.0.1", alice.port()));
        assertTrue(alice.manager().getConnectedPeers().isEmpty());
    }

    @Test
    void unreachablePeerFailsFast() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node ghost = startNode("ghost-id", "Ghost");
        int deadPort = ghost.port();
        ghost.manager().close();
        ghost.server().stop();

        assertThrows(IOException.class, () -> alice.manager().connect("127.0.0.1", deadPort));
    }

    @Test
    void simultaneousDialsConvergeToSingleSession() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        Node bob = startNode("bob-id", "Bob");

        CompletableFuture<PeerInfo> a = CompletableFuture.supplyAsync(() -> dial(alice, bob));
        CompletableFuture<PeerInfo> b = CompletableFuture.supplyAsync(() -> dial(bob, alice));
        CompletableFuture.allOf(a, b).get(5, TimeUnit.SECONDS);

        Thread.sleep(500);
        assertTrue(alice.manager().isConnected("bob-id"));
        assertTrue(bob.manager().isConnected("alice-id"));
        assertEquals(1, alice.manager().getConnectedPeers().size());
        assertEquals(1, bob.manager().getConnectedPeers().size());

        // The surviving session must be usable in both directions.
        BlockingQueue<ProtocolFrame> atBob = new LinkedBlockingQueue<>();
        BlockingQueue<ProtocolFrame> atAlice = new LinkedBlockingQueue<>();
        bob.manager().registerHandler(PacketType.CHAT_TEXT, (from, frame) -> atBob.add(frame));
        alice.manager().registerHandler(PacketType.CHAT_TEXT, (from, frame) -> atAlice.add(frame));
        alice.manager().send("bob-id", ProtocolFrame.of(PacketType.CHAT_TEXT, Map.of("text", "hi bob")));
        bob.manager().send("alice-id", ProtocolFrame.of(PacketType.CHAT_TEXT, Map.of("text", "hi alice")));
        assertNotNull(atBob.poll(2, TimeUnit.SECONDS));
        assertNotNull(atAlice.poll(2, TimeUnit.SECONDS));
    }

    @Test
    void sessionControlTypesCannotBeHijackedByHandlers() throws Exception {
        Node alice = startNode("alice-id", "Alice");
        assertThrows(IllegalArgumentException.class,
                () -> alice.manager().registerHandler(PacketType.HEARTBEAT, (from, frame) -> { }));
    }

    private static PeerInfo dial(Node from, Node to) {
        try {
            return from.manager().connect("127.0.0.1", to.port());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
