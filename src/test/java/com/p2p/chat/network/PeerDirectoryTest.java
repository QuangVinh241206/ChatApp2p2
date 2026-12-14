package com.p2p.chat.network;

import com.p2p.chat.model.PeerInfo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PeerDirectoryTest {

    private final List<PeerInfo> upserts = new ArrayList<>();
    private final List<String> removals = new ArrayList<>();
    private final PeerDirectory directory = new PeerDirectory(upserts::add, removals::add);

    @Test
    void peerStaysPresentWhileAnySignalIsActive() {
        PeerInfo radarBob = peer("bob", 12L);
        PeerInfo sessionBob = peer("bob", -1L);

        directory.onRadarPeerSeen(radarBob);
        directory.onPeerConnected(sessionBob);
        directory.onRadarPeerExpired(radarBob);

        assertTrue(removals.isEmpty(), "still connected over TCP");
        assertEquals(1, directory.list().size());

        directory.onPeerDisconnected(sessionBob);

        assertEquals(List.of("bob"), removals);
        assertTrue(directory.list().isEmpty());
    }

    @Test
    void mergedInfoKeepsRadarRtt() {
        directory.onPeerConnected(peer("bob", -1L));
        directory.onRadarPeerSeen(peer("bob", 7L));

        assertEquals(7L, directory.find("bob").orElseThrow().rttLatencyMs());
        assertEquals(2, upserts.size());
    }

    @Test
    void manualPeerIsRemovedOnDisconnect() {
        PeerInfo carol = peer("carol", -1L);
        directory.onPeerConnected(carol);
        directory.onPeerDisconnected(carol);

        assertEquals(List.of("carol"), removals);
    }

    @Test
    void expiryOfUnknownPeerIsIgnored() {
        directory.onRadarPeerExpired(peer("ghost", 1L));
        assertTrue(removals.isEmpty());
        assertTrue(upserts.isEmpty());
    }

    private static PeerInfo peer(String id, long rtt) {
        return new PeerInfo(id, id.toUpperCase(), "192.168.1.10", 9001, 9002,
                PeerInfo.PeerStatus.ONLINE, rtt, Instant.now());
    }
}
