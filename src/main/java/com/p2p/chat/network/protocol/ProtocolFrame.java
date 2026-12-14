package com.p2p.chat.network.protocol;

import java.util.Objects;

/**
 * One protocol message: a packet type, a small JSON header (metadata) and an optional raw binary payload.
 * <p>
 * Wire layout (see {@link ProtocolCodec}):
 * <pre>
 * [4B magic 'P2P2'][1B type code][4B headerLen][header JSON UTF-8][4B payloadLen][payload bytes]
 * </pre>
 */
public record ProtocolFrame(
        PacketType type,
        String headerJson,
        byte[] binaryPayload
) {
    public static final int MAGIC = 0x50325032; // "P2P2"

    private static final byte[] EMPTY = new byte[0];

    public ProtocolFrame {
        Objects.requireNonNull(type, "type must not be null");
        if (headerJson == null || headerJson.isBlank()) {
            headerJson = "{}";
        }
        if (binaryPayload == null) {
            binaryPayload = EMPTY;
        }
    }

    public static ProtocolFrame of(PacketType type) {
        return new ProtocolFrame(type, "{}", EMPTY);
    }

    public static ProtocolFrame of(PacketType type, Object header) {
        return new ProtocolFrame(type, JsonCodec.toJson(header), EMPTY);
    }

    public static ProtocolFrame of(PacketType type, Object header, byte[] payload) {
        return new ProtocolFrame(type, JsonCodec.toJson(header), payload);
    }

    /**
     * Deserializes the JSON header into the given type (records are supported).
     */
    public <T> T header(Class<T> headerType) throws ProtocolException {
        return JsonCodec.fromJson(headerJson, headerType);
    }

    public byte[] toBytes() {
        return ProtocolCodec.encode(this);
    }

    @Override
    public String toString() {
        return "ProtocolFrame[type=" + type + ", header=" + headerJson + ", payloadBytes=" + binaryPayload.length + "]";
    }
}
