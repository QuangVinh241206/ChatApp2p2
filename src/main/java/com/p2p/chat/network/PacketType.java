package com.p2p.chat.network;

/**
 * Binary-framed P2P wire protocol packet types exchanged over TCP sockets and UDP radar beacons.
 */
public enum PacketType {
    // UDP Local Radar
    DISCOVER_PING,
    DISCOVER_PONG,

    // TCP Session Handshake
    HELLO,
    HELLO_ACK,
    HEARTBEAT,

    // Chat & Media
    CHAT_TEXT,
    CHAT_IMAGE,
    CHAT_VOICE,

    // Chunked P2P File Transfer & Auto-Recovery
    FILE_OFFER,
    FILE_ACCEPT,
    FILE_REJECT,
    FILE_CHUNK,
    FILE_CHUNK_ACK,
    TRANSFER_PAUSE,
    TRANSFER_RESUME,
    TRANSFER_CANCEL,
    TRANSFER_COMPLETE,

    // P2P Groups
    GROUP_INVITE,
    GROUP_SYNC,
    GROUP_LEAVE
}
