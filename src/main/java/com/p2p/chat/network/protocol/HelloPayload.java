package com.p2p.chat.network.protocol;

/**
 * Header of HELLO / HELLO_ACK frames exchanged when a TCP session is opened.
 * The advertised ports are the ones the peer LISTENS on (not the ephemeral source port of the socket).
 */
public record HelloPayload(
        String peerId,
        String displayName,
        int controlPort,
        int transferPort,
        int protocolVersion,
        String appVersion
) {
}
