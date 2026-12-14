package com.p2p.chat.storage;

import com.p2p.chat.model.ChatMessage;

import java.util.List;

/**
 * Persistence contract for 1-to-1 and group chat messages in MongoDB.
 * TODO [Backend]: Implement MongoCollection<Document> CRUD + indexes on (conversationId, timestamp).
 */
public interface ChatRepository {

    void save(ChatMessage message);

    List<ChatMessage> findByConversation(String conversationId, int limit);
}
