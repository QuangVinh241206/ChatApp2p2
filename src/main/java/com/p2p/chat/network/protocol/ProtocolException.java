package com.p2p.chat.network.protocol;

import java.io.IOException;

/**
 * Raised when a peer sends malformed, oversized, or otherwise invalid protocol data.
 * The connection that produced it should be closed.
 */
public class ProtocolException extends IOException {

    public ProtocolException(String message) {
        super(message);
    }

    public ProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}
