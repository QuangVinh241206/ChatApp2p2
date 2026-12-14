package com.p2p.chat.storage;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.p2p.chat.model.GroupRoom;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MongoDB-backed {@link GroupRepository} storing P2P groups in the {@code groups} collection.
 */
public final class MongoGroupRepository implements GroupRepository {

    private static final Logger log = LoggerFactory.getLogger(MongoGroupRepository.class);
    private static final String COLLECTION_NAME = "groups";

    private final MongoConnectionManager mongoManager;
    private final AtomicBoolean indexesEnsured = new AtomicBoolean(false);

    public MongoGroupRepository(MongoConnectionManager mongoManager) {
        this.mongoManager = Objects.requireNonNull(mongoManager, "mongoManager");
    }

    @Override
    public void upsert(GroupRoom group) {
        MongoCollection<Document> col = collection();
        if (col == null || group == null) {
            return;
        }
        try {
            Document doc = new Document("groupId", group.groupId())
                    .append("name", group.name())
                    .append("creatorPeerId", group.creatorPeerId())
                    .append("memberPeerIds", group.memberPeerIds())
                    .append("createdAt", group.createdAt().toString());
            col.replaceOne(Filters.eq("groupId", group.groupId()), doc, new ReplaceOptions().upsert(true));
        } catch (Exception e) {
            log.warn("Failed to upsert group {} in MongoDB: {}", group.groupId(), e.getMessage());
        }
    }

    @Override
    public Optional<GroupRoom> findById(String groupId) {
        MongoCollection<Document> col = collection();
        if (col == null || groupId == null) {
            return Optional.empty();
        }
        try {
            Document doc = col.find(Filters.eq("groupId", groupId)).first();
            return doc == null ? Optional.empty() : Optional.of(fromDocument(doc));
        } catch (Exception e) {
            log.warn("Failed to find group {} in MongoDB: {}", groupId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<GroupRoom> findAll() {
        MongoCollection<Document> col = collection();
        if (col == null) {
            return List.of();
        }
        try {
            List<GroupRoom> groups = new ArrayList<>();
            for (Document doc : col.find()) {
                groups.add(fromDocument(doc));
            }
            return groups;
        } catch (Exception e) {
            log.warn("Failed to list groups from MongoDB: {}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void deleteById(String groupId) {
        MongoCollection<Document> col = collection();
        if (col == null || groupId == null) {
            return;
        }
        try {
            col.deleteOne(Filters.eq("groupId", groupId));
        } catch (Exception e) {
            log.warn("Failed to delete group {} from MongoDB: {}", groupId, e.getMessage());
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
                col.createIndex(Indexes.ascending("groupId"), new IndexOptions().unique(true));
            } catch (Exception e) {
                log.debug("Could not ensure index on {}: {}", COLLECTION_NAME, e.getMessage());
            }
        }
        return col;
    }

    @SuppressWarnings("unchecked")
    private static GroupRoom fromDocument(Document doc) {
        List<String> members = (List<String>) doc.get("memberPeerIds");
        String rawCreated = doc.getString("createdAt");
        Instant createdAt = rawCreated != null ? Instant.parse(rawCreated) : Instant.now();
        return new GroupRoom(
                doc.getString("groupId"),
                doc.getString("name"),
                doc.getString("creatorPeerId"),
                members != null ? members : List.of(),
                createdAt
        );
    }
}
