package com.p2p.chat.network.discovery;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.LocalIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Uses unicast probe targets on 127.0.0.1 (broadcast disabled) so the test is deterministic on any network.
 */
class UdpRadarServiceTest {

    private static final int BEACON_MS = 200;
    private static final int TIMEOUT_MS = 1_200;

    private final List<UdpRadarService> radars = new ArrayList<>();

    private static final class RecordingListener implements UdpRadarService.Listener {
        final BlockingQueue<PeerInfo> seen = new LinkedBlockingQueue<>();
        final BlockingQueue<PeerInfo> expired = new LinkedBlockingQueue<>();

        @Override
        public void onRadarPeerSeen(PeerInfo peer) {
            seen.add(peer);
        }

        @Override
        public void onRadarPeerExpired(PeerInfo peer) {
            expired.add(peer);
        }
    }

    @AfterEach
    void tearDown() {
        radars.forEach(UdpRadarService::stop);
    }

    @Test
    void peersDiscoverEachOtherAndMeasureRtt() throws Exception {
        int portA = freeUdpPort();
        int portB = freeUdpPort();
        RecordingListener listenerA = new RecordingListener();
        RecordingListener listenerB = new RecordingListener();

        UdpRadarService radarA = radar(portA, new LocalIdentity("radar-a", "Alice", "127.0.0.1", 9001, 9002), listenerA);
        UdpRadarService radarB = radar(portB, new LocalIdentity("radar-b", "Bob", "127.0.0.1", 9101, 9102), listenerB);
        radarB.addProbeTarget(new InetSocketAddress("127.0.0.1", portA)); // only B pings A
        radarA.start();
        radarB.start();

        // B learns about A from A's PONG, including a measured RTT.
        PeerInfo aSeenByB = awaitPeer(listenerB.seen, p -> p.peerId().equals("radar-a") && p.rttLatencyMs() >= 0);
        assertEquals("Alice", aSeenByB.displayName());
        assertEquals(9001, aSeenByB.controlPort());
        assertEquals(9002, aSeenByB.transferPort());
        assertEquals(PeerInfo.PeerStatus.ONLINE, aSeenByB.status());

        // A learns about B from B's PING (no RTT yet, since A never pinged B).
        PeerInfo bSeenByA = awaitPeer(listenerA.seen, p -> p.peerId().equals("radar-b"));
        assertEquals(9101, bSeenByA.controlPort());

        assertTrue(radarA.getPeers().stream().anyMatch(p -> p.peerId().equals("radar-b")));
        assertTrue(radarB.getPeers().stream().anyMatch(p -> p.peerId().equals("radar-a")));
    }

    @Test
    void silentPeerExpiresAfterTimeout() throws Exception {
        int portA = freeUdpPort();
        int portB = freeUdpPort();
        RecordingListener listenerA = new RecordingListener();

        UdpRadarService radarA = radar(portA, new LocalIdentity("radar-a", "Alice", "127.0.0.1", 9001, 9002), listenerA);
        UdpRadarService radarB = radar(portB, new LocalIdentity("radar-b", "Bob", "127.0.0.1", 9101, 9102),
                new RecordingListener());
        radarB.addProbeTarget(new InetSocketAddress("127.0.0.1", portA));
        radarA.start();
        radarB.start();
        awaitPeer(listenerA.seen, p -> p.peerId().equals("radar-b"));

        radarB.stop();

        PeerInfo expired = awaitPeer(listenerA.expired, p -> p.peerId().equals("radar-b"));
        assertEquals(PeerInfo.PeerStatus.OFFLINE, expired.status());
        assertTrue(radarA.getPeers().isEmpty());
    }

    @Test
    void ownBeaconsAreIgnored() throws Exception {
        int port = freeUdpPort();
        RecordingListener listener = new RecordingListener();
        UdpRadarService radar = radar(port, new LocalIdentity("solo", "Solo", "127.0.0.1", 9001, 9002), listener);
        radar.addProbeTarget(new InetSocketAddress("127.0.0.1", port)); // ping ourselves
        radar.start();

        Thread.sleep(BEACON_MS * 4L);

        assertTrue(listener.seen.isEmpty());
        assertTrue(radar.getPeers().isEmpty());
    }

    private UdpRadarService radar(int port, LocalIdentity identity, UdpRadarService.Listener listener) {
        UdpRadarService radar = new UdpRadarService(port, BEACON_MS, TIMEOUT_MS, identity, listener);
        radar.setBroadcastEnabled(false);
        radars.add(radar);
        return radar;
    }

    private static PeerInfo awaitPeer(BlockingQueue<PeerInfo> queue, Predicate<PeerInfo> condition)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 4_000;
        while (System.currentTimeMillis() < deadline) {
            PeerInfo peer = queue.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (peer != null && condition.test(peer)) {
                return peer;
            }
        }
        assertNotNull(null, "Expected radar event did not arrive in time");
        return null;
    }

    private static int freeUdpPort() throws SocketException {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
