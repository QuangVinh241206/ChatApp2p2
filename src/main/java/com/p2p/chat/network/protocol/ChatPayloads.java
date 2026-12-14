package com.p2p.chat.network.protocol;

import java.time.Instant;

/**
 * JSON header payloads for Phase 3 P2P chat frames ({@code CHAT_TEXT}, {@code CHAT_IMAGE}, {@code CHAT_VOICE}).
 */
public final class ChatPayloads {

    private ChatPayloads() {
    }

    /**
     * Header for {@link PacketType#CHAT_TEXT}.
     */
    public record TextMessage(
            String messageId,
            String groupId,
            boolean groupMessage,
            String senderId,
            String senderName,
            String textContent,
            Instant timestamp
    ) {
    }

    /**
     * Header for {@link PacketType#CHAT_IMAGE} and {@link PacketType#CHAT_VOICE}.
     * The raw image or WAV bytes are carried in the frame's binary payload.
     */
    public record MediaMessage(
            String messageId,
            String groupId,
            boolean groupMessage,
            String senderId,
            String senderName,
            String fileName,
            long sizeBytes,
            int voiceDurationSeconds,
            Instant timestamp
    ) {
    }
}
