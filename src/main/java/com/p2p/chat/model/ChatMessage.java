package com.p2p.chat.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable chat message DTO shared between the P2P Backend and JavaFX Frontend.
 */
public record ChatMessage(
        String messageId,
        String conversationId,
        boolean groupMessage,
        String senderId,
        String senderName,
        MessageType type,
        String textContent,
        String attachmentPath,
        String attachmentName,
        long attachmentSizeBytes,
        int voiceDurationSeconds,
        String transferId,
        Instant timestamp
) {
    public ChatMessage {
        Objects.requireNonNull(messageId, "messageId must not be null");
        Objects.requireNonNull(conversationId, "conversationId must not be null");
        Objects.requireNonNull(senderId, "senderId must not be null");
        if (type == null) {
            type = MessageType.TEXT;
        }
        if (timestamp == null) {
            timestamp = Instant.now();
        }
    }
}
