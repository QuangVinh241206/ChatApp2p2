package com.p2p.chat.network.protocol;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Encodes/decodes {@link ProtocolFrame}s for TCP streams and UDP datagrams.
 * <p>
 * Length-prefixing solves TCP stream coalescing/fragmentation: the reader always knows exactly how many bytes
 * belong to the current frame. Size limits protect against malicious or corrupted length fields.
 */
public final class ProtocolCodec {

    /** Bumped only on incompatible wire changes. Peers with a different version are rejected at handshake. */
    public static final int PROTOCOL_VERSION = 1;

    public static final int MAX_HEADER_BYTES = 64 * 1024;
    public static final int MAX_PAYLOAD_BYTES = 32 * 1024 * 1024;

    /** magic + type + headerLen + payloadLen */
    public static final int FIXED_OVERHEAD_BYTES = 4 + 1 + 4 + 4;

    private ProtocolCodec() {
    }

    public static byte[] encode(ProtocolFrame frame) {
        byte[] header = frame.headerJson().getBytes(StandardCharsets.UTF_8);
        byte[] payload = frame.binaryPayload();
        if (header.length > MAX_HEADER_BYTES) {
            throw new IllegalArgumentException("Header too large: " + header.length + " bytes (max " + MAX_HEADER_BYTES + ")");
        }
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Payload too large: " + payload.length + " bytes (max " + MAX_PAYLOAD_BYTES + ")");
        }

        ByteBuffer buffer = ByteBuffer.allocate(FIXED_OVERHEAD_BYTES + header.length + payload.length);
        buffer.putInt(ProtocolFrame.MAGIC);
        buffer.put(frame.type().code());
        buffer.putInt(header.length);
        buffer.put(header);
        buffer.putInt(payload.length);
        buffer.put(payload);
        return buffer.array();
    }

    /**
     * Writes one frame. Callers sharing a stream across threads must serialize calls (see PeerConnection).
     */
    public static void write(DataOutputStream out, ProtocolFrame frame) throws IOException {
        out.write(encode(frame));
    }

    /**
     * Blocks until one complete frame is read.
     *
     * @throws EOFException      if the stream ends (peer closed the connection)
     * @throws ProtocolException if the data is not a valid frame
     */
    public static ProtocolFrame read(DataInputStream in) throws IOException {
        int magic = in.readInt();
        if (magic != ProtocolFrame.MAGIC) {
            throw new ProtocolException(String.format("Invalid frame magic 0x%08X", magic));
        }
        PacketType type = PacketType.fromCode(in.readByte());

        int headerLength = in.readInt();
        checkLength("header", headerLength, MAX_HEADER_BYTES);
        byte[] header = new byte[headerLength];
        in.readFully(header);

        int payloadLength = in.readInt();
        checkLength("payload", payloadLength, MAX_PAYLOAD_BYTES);
        byte[] payload = new byte[payloadLength];
        in.readFully(payload);

        return new ProtocolFrame(type, new String(header, StandardCharsets.UTF_8), payload);
    }

    /**
     * Decodes a single frame contained in a UDP datagram.
     */
    public static ProtocolFrame decode(byte[] data, int offset, int length) throws ProtocolException {
        try {
            return read(new DataInputStream(new ByteArrayInputStream(data, offset, length)));
        } catch (ProtocolException e) {
            throw e;
        } catch (IOException e) {
            throw new ProtocolException("Truncated frame (" + length + " bytes)", e);
        }
    }

    private static void checkLength(String field, int length, int max) throws ProtocolException {
        if (length < 0 || length > max) {
            throw new ProtocolException("Invalid " + field + " length " + length + " (max " + max + ")");
        }
    }
}
