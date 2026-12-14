package com.p2p.chat.network.protocol;

/**
 * Header of a HELLO_REJECT frame, explaining why the handshake was refused.
 */
public record HelloRejectPayload(String reason) {
}
