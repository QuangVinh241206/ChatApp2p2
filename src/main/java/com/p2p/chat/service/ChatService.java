package com.p2p.chat.service;

import com.p2p.chat.model.ChatMessage;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Handles P2P 1-to-1 and group messaging (text, inline images, voice notes) and chat log queries.
 */
public interface ChatService {

    CompletableFuture<ChatMessage> sendText(String targetId, boolean isGroup, String text);

    CompletableFuture<ChatMessage> sendImage(String targetId, boolean isGroup, Path imagePath);

    CompletableFuture<ChatMessage> sendVoice(String targetId, boolean isGroup, Path voiceAudioPath, int durationSeconds);

    CompletableFuture<List<ChatMessage>> getConversationHistory(String conversationId, int limit);
}
