package com.p2p.chat.network.protocol;

import java.time.Instant;
import java.util.List;

/**
 * JSON header payloads for Phase 3 P2P group synchronization frames
 * ({@code GROUP_INVITE}, {@code GROUP_SYNC}, {@code GROUP_LEAVE}).
 */
public final class GroupPayloads {

    private GroupPayloads() {
    }

    /**
     * Header for {@link PacketType#GROUP_INVITE} and {@link PacketType#GROUP_SYNC}.
     */
    public record GroupSync(
            String groupId,
            String name,
            String creatorPeerId,
            List<String> memberPeerIds,
            Instant createdAt
    ) {
        public GroupSync {
            memberPeerIds = memberPeerIds == null ? List.of() : List.copyOf(memberPeerIds);
        }
    }

    /**
     * Header for {@link PacketType#GROUP_LEAVE}.
     */
    public record GroupLeave(
            String groupId,
            String leavingPeerId,
            String leavingDisplayName
    ) {
    }
}
