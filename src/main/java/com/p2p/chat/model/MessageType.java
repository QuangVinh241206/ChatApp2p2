package com.p2p.chat.model;

/**
 * Supported message payload types in 1-to-1 and group P2P chats.
 */
public enum MessageType {
    TEXT,
    IMAGE,
    VOICE,
    FILE,
    FOLDER_ZIP,
    SYSTEM
}
