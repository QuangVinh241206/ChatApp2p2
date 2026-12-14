package com.p2p.chat.network.protocol;

/**
 * Header of DISCOVER_PING / DISCOVER_PONG UDP datagrams.
 * <p>
 * {@code echoNanos} is an opaque value set by the PING sender ({@code System.nanoTime()}) and copied back
 * unchanged in the PONG, so the original sender can compute the round-trip time with its own clock.
 */
public record DiscoveryPayload(
        String peerId,
        String displayName,
        int controlPort,
        int transferPort,
        int protocolVersion,
        long echoNanos
) {
}
