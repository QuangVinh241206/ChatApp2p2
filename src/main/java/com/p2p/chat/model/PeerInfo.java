package com.p2p.chat.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Represents a peer discovered on the LAN or connected directly via IP/port.
 */
public record PeerInfo(
        String peerId,
        String displayName,
        String ipAddress,
        int controlPort,
        int transferPort,
        PeerStatus status,
        long rttLatencyMs,
        Instant lastSeenAt
) {
    public enum PeerStatus {
        ONLINE,
        BUSY,
        OFFLINE
    }

    public PeerInfo {
        Objects.requireNonNull(peerId, "peerId must not be null");
        Objects.requireNonNull(ipAddress, "ipAddress must not be null");
        if (displayName == null || displayName.isBlank()) {
            displayName = ipAddress;
        }
        if (status == null) {
            status = PeerStatus.ONLINE;
        }
        if (lastSeenAt == null) {
            lastSeenAt = Instant.now();
        }
    }
}
