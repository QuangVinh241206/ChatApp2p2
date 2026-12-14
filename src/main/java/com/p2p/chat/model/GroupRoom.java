package com.p2p.chat.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Represents a P2P group room for collaborative chat and multi-peer file distribution.
 */
public record GroupRoom(
        String groupId,
        String name,
        String creatorPeerId,
        List<String> memberPeerIds,
        Instant createdAt
) {
    public GroupRoom {
        Objects.requireNonNull(groupId, "groupId must not be null");
        Objects.requireNonNull(name, "name must not be null");
        memberPeerIds = memberPeerIds == null ? List.of() : List.copyOf(memberPeerIds);
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
