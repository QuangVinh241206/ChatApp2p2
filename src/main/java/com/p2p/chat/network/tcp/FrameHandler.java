package com.p2p.chat.network.tcp;

import com.p2p.chat.network.protocol.ProtocolFrame;

/**
 * Handles an application-level frame (chat, file, group...) received from a connected peer.
 * <p>
 * Handlers run on the connection's reader virtual thread: keep them short, or hand long work
 * (disk I/O, decoding big payloads) to another virtual thread so the peer's next frames are not delayed.
 */
@FunctionalInterface
public interface FrameHandler {

    void handle(PeerConnection from, ProtocolFrame frame) throws Exception;
}
