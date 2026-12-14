package com.p2p.chat;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.PeerInfo;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class AppEventBusTest {

    @Test
    void publishesAndDeliversTypedEventsToSubscribers() {
        AppEventBus bus = new AppEventBus();
        AtomicReference<PeerInfo> received = new AtomicReference<>();

        bus.subscribe(AppEvent.PeerDiscoveredEvent.class, e -> received.set(e.peer()));

        PeerInfo peer = new PeerInfo(
                "p1", "Alice", "192.168.1.20", 9001, 9002,
                PeerInfo.PeerStatus.ONLINE, 3L, Instant.now()
        );
        bus.publish(new AppEvent.PeerDiscoveredEvent(peer));

        assertNotNull(received.get());
        assertEquals("Alice", received.get().displayName());
    }
}
