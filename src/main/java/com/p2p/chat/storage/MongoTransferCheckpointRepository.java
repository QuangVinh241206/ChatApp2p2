package com.p2p.chat.storage;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.p2p.chat.transfer.TransferCheckpoint;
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
 * MongoDB-backed {@link TransferCheckpointRepository} for {@code transfer_checkpoints}.
 */
public final class MongoTransferCheckpointRepository implements TransferCheckpointRepository {

    private static final Logger log = LoggerFactory.getLogger(MongoTransferCheckpointRepository.class);
    private static final String COLLECTION_NAME = "transfer_checkpoints";

    private final MongoConnectionManager mongoManager;
    private final AtomicBoolean indexesEnsured = new AtomicBoolean(false);

    public MongoTransferCheckpointRepository(MongoConnectionManager mongoManager) {
        this.mongoManager = Objects.requireNonNull(mongoManager, "mongoManager");
    }

    @Override
    public void upsert(TransferCheckpoint cp) {
        MongoCollection<Document> col = collection();
        if (col == null || cp == null) {
            return;
        }
        try {
            Document doc = new Document("transferId", cp.transferId())
                    .append("fileName", cp.fileName())
                    .append("totalBytes", cp.totalBytes())
                    .append("chunkSize", cp.chunkSize())
                    .append("totalChunks", cp.totalChunks())
                    .append("sha256", cp.sha256())
                    .append("zippedFolder", cp.zippedFolder())
                    .append("tempFilePath", cp.tempFilePath())
                    .append("completedChunksBase64", cp.completedChunksBase64())
                    .append("completedChunkIndices", TransferCheckpoint.toIndexList(cp.toBitSet()))
                    .append("updatedAt", cp.updatedAt().toString());
            col.replaceOne(Filters.eq("transferId", cp.transferId()), doc, new ReplaceOptions().upsert(true));
        } catch (Exception e) {
            log.debug("Failed to upsert checkpoint {} in MongoDB: {}", cp.transferId(), e.getMessage());
        }
    }

    @Override
    public Optional<TransferCheckpoint> findByTransferId(String transferId) {
        MongoCollection<Document> col = collection();
        if (col == null || transferId == null) {
            return Optional.empty();
        }
        try {
            Document doc = col.find(Filters.eq("transferId", transferId)).first();
            return doc == null ? Optional.empty() : Optional.of(fromDocument(doc));
        } catch (Exception e) {
            log.debug("Failed to find checkpoint {} in MongoDB: {}", transferId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public List<TransferCheckpoint> findAll() {
        MongoCollection<Document> col = collection();
        if (col == null) {
            return List.of();
        }
        try {
            List<TransferCheckpoint> result = new ArrayList<>();
            for (Document doc : col.find()) {
                result.add(fromDocument(doc));
            }
            return result;
        } catch (Exception e) {
            log.debug("Failed to list checkpoints from MongoDB: {}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void deleteByTransferId(String transferId) {
        MongoCollection<Document> col = collection();
        if (col == null || transferId == null) {
            return;
        }
        try {
            col.deleteOne(Filters.eq("transferId", transferId));
        } catch (Exception e) {
            log.debug("Failed to delete checkpoint {} from MongoDB: {}", transferId, e.getMessage());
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
                col.createIndex(Indexes.ascending("transferId"), new IndexOptions().unique(true));
            } catch (Exception e) {
                log.debug("Could not ensure index on {}: {}", COLLECTION_NAME, e.getMessage());
            }
        }
        return col;
    }

    @SuppressWarnings("unchecked")
    private static TransferCheckpoint fromDocument(Document doc) {
        String bitSetBase64 = doc.getString("completedChunksBase64");
        if (bitSetBase64 == null) {
            List<Integer> indices = (List<Integer>) doc.get("completedChunkIndices");
            bitSetBase64 = TransferCheckpoint.encodeBitSet(TransferCheckpoint.fromIndexList(indices));
        }
        String rawUpdated = doc.getString("updatedAt");
        Instant updatedAt = rawUpdated != null ? Instant.parse(rawUpdated) : Instant.now();
        Number totalBytes = (Number) doc.get("totalBytes");
        Number chunkSize = (Number) doc.get("chunkSize");
        Number totalChunks = (Number) doc.get("totalChunks");

        return new TransferCheckpoint(
                doc.getString("transferId"),
                doc.getString("fileName"),
                totalBytes != null ? totalBytes.longValue() : 0L,
                chunkSize != null ? chunkSize.intValue() : 65536,
                totalChunks != null ? totalChunks.intValue() : 0,
                doc.getString("sha256"),
                Boolean.TRUE.equals(doc.getBoolean("zippedFolder")),
                doc.getString("tempFilePath"),
                bitSetBase64,
                updatedAt
        );
    }
}
