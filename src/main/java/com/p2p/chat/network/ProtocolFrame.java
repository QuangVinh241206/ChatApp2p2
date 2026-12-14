package com.p2p.chat.network;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Length-prefixed wire frame for pure P2P TCP communication:
 * [4-byte magic 'P2P2'][1-byte PacketType ordinal][4-byte headerJsonLen][headerJson UTF-8][4-byte binaryLen][binaryPayload]
 */
public record ProtocolFrame(
        PacketType type,
        String headerJson,
        byte[] binaryPayload
) {
    public static final int MAGIC = 0x50325032; // "P2P2"

    public ProtocolFrame {
        if (headerJson == null) {
            headerJson = "{}";
        }
        if (binaryPayload == null) {
            binaryPayload = new byte[0];
        }
    }

    public byte[] toBytes() {
        byte[] headerBytes = headerJson.getBytes(StandardCharsets.UTF_8);
        int totalLength = 4 + 1 + 4 + headerBytes.length + 4 + binaryPayload.length;
        ByteBuffer buffer = ByteBuffer.allocate(totalLength);
        buffer.putInt(MAGIC);
        buffer.put((byte) type.ordinal());
        buffer.putInt(headerBytes.length);
        buffer.put(headerBytes);
        buffer.putInt(binaryPayload.length);
        buffer.put(binaryPayload);
        return buffer.array();
    }
}
