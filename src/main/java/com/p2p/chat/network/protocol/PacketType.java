package com.p2p.chat.network.protocol;

/**
 * Packet types of the ChatApp2p2 wire protocol.
 * <p>
 * Each type has a FIXED one-byte wire code. Never reuse or renumber an existing code:
 * peers running different builds must still understand each other. Add new types with new codes only.
 */
public enum PacketType {

    // UDP Local Radar
    DISCOVER_PING(0x01),
    DISCOVER_PONG(0x02),

    // TCP session lifecycle
    HELLO(0x10),
    HELLO_ACK(0x11),
    HELLO_REJECT(0x12),
    HEARTBEAT(0x13),
    BYE(0x14),

    // Chat & media
    CHAT_TEXT(0x20),
    CHAT_IMAGE(0x21),
    CHAT_VOICE(0x22),

    // Chunked P2P file transfer & auto-recovery
    FILE_OFFER(0x30),
    FILE_ACCEPT(0x31),
    FILE_REJECT(0x32),
    FILE_CHUNK(0x33),
    FILE_CHUNK_ACK(0x34),
    TRANSFER_PAUSE(0x35),
    TRANSFER_RESUME(0x36),
    TRANSFER_CANCEL(0x37),
    TRANSFER_COMPLETE(0x38),

    // P2P groups
    GROUP_INVITE(0x40),
    GROUP_SYNC(0x41),
    GROUP_LEAVE(0x42);

    private static final PacketType[] BY_CODE = new PacketType[256];

    static {
        for (PacketType type : values()) {
            if (BY_CODE[type.code] != null) {
                throw new IllegalStateException("Duplicate packet code 0x" + Integer.toHexString(type.code));
            }
            BY_CODE[type.code] = type;
        }
    }

    private final int code;

    PacketType(int code) {
        this.code = code;
    }

    public byte code() {
        return (byte) code;
    }

    public static PacketType fromCode(byte rawCode) throws ProtocolException {
        PacketType type = BY_CODE[rawCode & 0xFF];
        if (type == null) {
            throw new ProtocolException(String.format("Unknown packet type code: 0x%02X", rawCode & 0xFF));
        }
        return type;
    }

    /**
     * Session-level packets are handled internally by the network layer and cannot be bound to custom handlers.
     */
    public boolean isSessionControl() {
        return switch (this) {
            case DISCOVER_PING, DISCOVER_PONG, HELLO, HELLO_ACK, HELLO_REJECT, HEARTBEAT, BYE -> true;
            default -> false;
        };
    }
}
