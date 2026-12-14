package com.p2p.chat.transfer;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.p2p.chat.network.protocol.JsonCodec;
import com.p2p.chat.storage.MongoConnectionManager;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Dual-backed checkpoint store for Pause/Resume and Auto-Recovery:
 * <ul>
 *   <li>Always writes a local atomic JSON checkpoint under {@code <tempDir>/checkpoints/} so resume works offline.</li>
 *   <li>When MongoDB is connected, also mirrors checkpoints in the {@code transfer_checkpoints} collection.</li>
 * </ul>
 */
public final class TransferCheckpointStore {

    private static final Logger log = LoggerFactory.getLogger(TransferCheckpointStore.class);
    private static final String COLLECTION_NAME = "transfer_checkpoints";

    private final Path checkpointDir;
    private final MongoConnectionManager mongoManager;

    public TransferCheckpointStore(Path tempDir, MongoConnectionManager mongoManager) {
        this.checkpointDir = tempDir.resolve("checkpoints");
        this.mongoManager = mongoManager;
    }

    public void save(TransferCheckpoint checkpoint) {
        saveLocal(checkpoint);
        saveMongo(checkpoint);
    }

    public Optional<TransferCheckpoint> load(String transferId) {
        Optional<TransferCheckpoint> local = loadLocal(transferId);
        if (local.isPresent()) {
            return local;
        }
        return loadMongo(transferId);
    }

    public void delete(String transferId) {
        deleteLocal(transferId);
        deleteMongo(transferId);
    }

    // ------------------------------------------------------------------ local file backend

    private void saveLocal(TransferCheckpoint checkpoint) {
        try {
            Files.createDirectories(checkpointDir);
            Path target = fileFor(checkpoint.transferId());
            Path tmp = checkpointDir.resolve(sanitize(checkpoint.transferId()) + ".json.tmp");
            Files.writeString(tmp, JsonCodec.toJson(checkpoint));
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // Fallback without ATOMIC_MOVE on filesystems that do not support it across temp moves
            try {
                Files.writeString(fileFor(checkpoint.transferId()), JsonCodec.toJson(checkpoint));
            } catch (IOException ex) {
                log.warn("Failed to persist local checkpoint {}: {}", checkpoint.transferId(), ex.getMessage());
            }
        }
    }

    private Optional<TransferCheckpoint> loadLocal(String transferId) {
        Path file = fileFor(transferId);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonCodec.fromJson(Files.readString(file), TransferCheckpoint.class));
        } catch (IOException e) {
            log.warn("Corrupted local checkpoint {}: {}", transferId, e.getMessage());
            return Optional.empty();
        }
    }

    private void deleteLocal(String transferId) {
        try {
            Files.deleteIfExists(fileFor(transferId));
        } catch (IOException e) {
            log.debug("Could not delete local checkpoint {}: {}", transferId, e.getMessage());
        }
    }

    private Path fileFor(String transferId) {
        return checkpointDir.resolve(sanitize(transferId) + ".json");
    }

    private static String sanitize(String id) {
        return id.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    // ------------------------------------------------------------------ MongoDB backend (optional)

    private MongoCollection<Document> mongoCollection() {
        if (mongoManager == null || !mongoManager.isConnected()) {
            return null;
        }
        MongoDatabase db = mongoManager.getDatabase();
        return db == null ? null : db.getCollection(COLLECTION_NAME);
    }

    private void saveMongo(TransferCheckpoint cp) {
        MongoCollection<Document> col = mongoCollection();
        if (col == null) {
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
            log.debug("Could not mirror checkpoint {} to MongoDB: {}", cp.transferId(), e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Optional<TransferCheckpoint> loadMongo(String transferId) {
        MongoCollection<Document> col = mongoCollection();
        if (col == null) {
            return Optional.empty();
        }
        try {
            Document doc = col.find(Filters.eq("transferId", transferId)).first();
            if (doc == null) {
                return Optional.empty();
            }
            String bitSetBase64 = doc.getString("completedChunksBase64");
            if (bitSetBase64 == null) {
                List<Integer> indices = (List<Integer>) doc.get("completedChunkIndices");
                bitSetBase64 = TransferCheckpoint.encodeBitSet(TransferCheckpoint.fromIndexList(indices));
            }
            Instant updatedAt = doc.getString("updatedAt") != null
                    ? Instant.parse(doc.getString("updatedAt"))
                    : Instant.now();
            return Optional.of(new TransferCheckpoint(
                    doc.getString("transferId"),
                    doc.getString("fileName"),
                    doc.getLong("totalBytes"),
                    doc.getInteger("chunkSize"),
                    doc.getInteger("totalChunks"),
                    doc.getString("sha256"),
                    Boolean.TRUE.equals(doc.getBoolean("zippedFolder")),
                    doc.getString("tempFilePath"),
                    bitSetBase64,
                    updatedAt
            ));
        } catch (Exception e) {
            log.debug("Could not load checkpoint {} from MongoDB: {}", transferId, e.getMessage());
            return Optional.empty();
        }
    }

    private void deleteMongo(String transferId) {
        MongoCollection<Document> col = mongoCollection();
        if (col == null) {
            return;
        }
        try {
            col.deleteOne(Filters.eq("transferId", transferId));
        } catch (Exception e) {
            log.debug("Could not delete checkpoint {} from MongoDB: {}", transferId, e.getMessage());
        }
    }
}
