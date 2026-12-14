package com.p2p.chat.storage;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.MessageType;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MongoDB-backed {@link ChatRepository} storing 1-to-1 and group chat messages in the {@code chats} collection.
 */
public final class MongoChatRepository implements ChatRepository {

    private static final Logger log = LoggerFactory.getLogger(MongoChatRepository.class);
    private static final String COLLECTION_NAME = "chats";

    private final MongoConnectionManager mongoManager;
    private final AtomicBoolean indexesEnsured = new AtomicBoolean(false);

    public MongoChatRepository(MongoConnectionManager mongoManager) {
        this.mongoManager = Objects.requireNonNull(mongoManager, "mongoManager");
    }

    @Override
    public void save(ChatMessage message) {
        MongoCollection<Document> col = collection();
        if (col == null || message == null) {
            return;
        }
        try {
            Document doc = new Document("messageId", message.messageId())
                    .append("conversationId", message.conversationId())
                    .append("groupMessage", message.groupMessage())
                    .append("senderId", message.senderId())
                    .append("senderName", message.senderName())
                    .append("type", message.type().name())
                    .append("textContent", message.textContent())
                    .append("attachmentPath", message.attachmentPath())
                    .append("attachmentName", message.attachmentName())
                    .append("attachmentSizeBytes", message.attachmentSizeBytes())
                    .append("voiceDurationSeconds", message.voiceDurationSeconds())
                    .append("transferId", message.transferId())
                    .append("timestamp", message.timestamp().toString());
            col.replaceOne(Filters.eq("messageId", message.messageId()), doc, new ReplaceOptions().upsert(true));
        } catch (Exception e) {
            log.warn("Failed to persist chat message {} to MongoDB: {}", message.messageId(), e.getMessage());
        }
    }

    @Override
    public List<ChatMessage> findByConversation(String conversationId, int limit) {
        MongoCollection<Document> col = collection();
        if (col == null || conversationId == null || conversationId.isBlank()) {
            return List.of();
        }
        try {
            int safeLimit = Math.max(1, limit);
            List<ChatMessage> result = new ArrayList<>();
            for (Document doc : col.find(Filters.eq("conversationId", conversationId))
                    .sort(Sorts.descending("timestamp"))
                    .limit(safeLimit)) {
                result.add(fromDocument(doc));
            }
            Collections.reverse(result); // return chronological order (oldest -> newest)
            return result;
        } catch (Exception e) {
            log.warn("Failed to query chat history for {}: {}", conversationId, e.getMessage());
            return List.of();
        }
    }

    private MongoCollection<Document> collection() {
        if (!mongoManager.isConnected()) {
            return null;
        }
        MongoDatabase db = mongoManager.getDatabase();
        if (db == null) {
            return null;
        }
        MongoCollection<Document> col = db.getCollection(COLLECTION_NAME);
        if (indexesEnsured.compareAndSet(false, true)) {
            try {
                col.createIndex(Indexes.compoundIndex(Indexes.ascending("conversationId"), Indexes.descending("timestamp")));
            } catch (Exception e) {
                log.debug("Could not ensure index on {}: {}", COLLECTION_NAME, e.getMessage());
            }
        }
        return col;
    }

    private static ChatMessage fromDocument(Document doc) {
        String rawType = doc.getString("type");
        MessageType type = rawType != null ? MessageType.valueOf(rawType) : MessageType.TEXT;
        String rawTs = doc.getString("timestamp");
        Instant ts = rawTs != null ? Instant.parse(rawTs) : Instant.now();
        Number sizeNum = (Number) doc.get("attachmentSizeBytes");
        Number durNum = (Number) doc.get("voiceDurationSeconds");

        return new ChatMessage(
                doc.getString("messageId"),
                doc.getString("conversationId"),
                Boolean.TRUE.equals(doc.getBoolean("groupMessage")),
                doc.getString("senderId"),
                doc.getString("senderName"),
                type,
                doc.getString("textContent"),
                doc.getString("attachmentPath"),
                doc.getString("attachmentName"),
                sizeNum != null ? sizeNum.longValue() : 0L,
                durNum != null ? durNum.intValue() : 0,
                doc.getString("transferId"),
                ts
        );
    }
}
