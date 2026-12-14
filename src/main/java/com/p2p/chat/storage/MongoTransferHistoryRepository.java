package com.p2p.chat.storage;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * MongoDB-backed {@link TransferHistoryRepository} storing completed/failed transfer records in {@code transfer_history}.
 */
public final class MongoTransferHistoryRepository implements TransferHistoryRepository {

    private static final Logger log = LoggerFactory.getLogger(MongoTransferHistoryRepository.class);
    private static final String COLLECTION_NAME = "transfer_history";

    private final MongoConnectionManager mongoManager;
    private final AtomicBoolean indexesEnsured = new AtomicBoolean(false);

    public MongoTransferHistoryRepository(MongoConnectionManager mongoManager) {
        this.mongoManager = Objects.requireNonNull(mongoManager, "mongoManager");
    }

    @Override
    public void save(TransferHistoryRecord record) {
        MongoCollection<Document> col = collection();
        if (col == null || record == null) {
            return;
        }
        try {
            String id = record.id() != null && !record.id().isBlank() ? record.id() : UUID.randomUUID().toString();
            Document doc = new Document("id", id)
                    .append("transferId", record.transferId())
                    .append("peerOrGroupId", record.peerOrGroupId())
                    .append("peerOrGroupName", record.peerOrGroupName())
                    .append("groupTransfer", record.groupTransfer())
                    .append("direction", record.direction() != null ? record.direction().name() : TransferDirection.SEND.name())
                    .append("fileName", record.fileName())
                    .append("fileSizeBytes", record.fileSizeBytes())
                    .append("zippedFolder", record.zippedFolder())
                    .append("status", record.status() != null ? record.status().name() : TransferStatus.COMPLETED.name())
                    .append("localFilePath", record.localFilePath())
                    .append("sha256Checksum", record.sha256Checksum())
                    .append("averageSpeedBytesPerSec", record.averageSpeedBytesPerSec())
                    .append("startedAt", record.startedAt() != null ? record.startedAt().toString() : Instant.now().toString())
                    .append("completedAt", record.completedAt() != null ? record.completedAt().toString() : Instant.now().toString());
            col.replaceOne(Filters.eq("id", id), doc, new ReplaceOptions().upsert(true));
        } catch (Exception e) {
            log.warn("Failed to save transfer history record {} to MongoDB: {}", record.transferId(), e.getMessage());
        }
    }

    @Override
    public List<TransferHistoryRecord> search(
            String keyword,
            TransferDirection direction,
            TransferStatus status,
            int limit
    ) {
        MongoCollection<Document> col = collection();
        if (col == null) {
            return List.of();
        }
        try {
            List<Bson> predicates = new ArrayList<>();
            if (keyword != null && !keyword.isBlank()) {
                Pattern regex = Pattern.compile(Pattern.quote(keyword.trim()), Pattern.CASE_INSENSITIVE);
                predicates.add(Filters.or(
                        Filters.regex("fileName", regex),
                        Filters.regex("peerOrGroupName", regex)
                ));
            }
            if (direction != null) {
                predicates.add(Filters.eq("direction", direction.name()));
            }
            if (status != null) {
                predicates.add(Filters.eq("status", status.name()));
            }

            Bson filter = predicates.isEmpty() ? new Document() : Filters.and(predicates);
            int safeLimit = Math.max(1, limit);
            List<TransferHistoryRecord> results = new ArrayList<>();
            for (Document doc : col.find(filter).sort(Sorts.descending("startedAt")).limit(safeLimit)) {
                results.add(fromDocument(doc));
            }
            return results;
        } catch (Exception e) {
            log.warn("Failed to query transfer history from MongoDB: {}", e.getMessage());
            return List.of();
        }
    }

    public Optional<TransferHistoryRecord> findById(String id) {
        MongoCollection<Document> col = collection();
        if (col == null || id == null) {
            return Optional.empty();
        }
        try {
            Document doc = col.find(Filters.eq("id", id)).first();
            return doc == null ? Optional.empty() : Optional.of(fromDocument(doc));
        } catch (Exception e) {
            log.warn("Failed to find transfer history record {}: {}", id, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void deleteById(String id) {
        MongoCollection<Document> col = collection();
        if (col == null || id == null) {
            return;
        }
        try {
            col.deleteOne(Filters.eq("id", id));
        } catch (Exception e) {
            log.warn("Failed to delete transfer history record {}: {}", id, e.getMessage());
        }
    }

    @Override
    public void clearAll() {
        MongoCollection<Document> col = collection();
        if (col == null) {
            return;
        }
        try {
            col.deleteMany(new Document());
        } catch (Exception e) {
            log.warn("Failed to clear transfer history: {}", e.getMessage());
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
                col.createIndex(Indexes.descending("startedAt"));
                col.createIndex(Indexes.compoundIndex(Indexes.text("fileName"), Indexes.text("peerOrGroupName")));
            } catch (Exception e) {
                log.debug("Could not ensure indexes on {}: {}", COLLECTION_NAME, e.getMessage());
            }
        }
        return col;
    }

    private static TransferHistoryRecord fromDocument(Document doc) {
        String rawDir = doc.getString("direction");
        String rawStatus = doc.getString("status");
        Number sizeNum = (Number) doc.get("fileSizeBytes");
        Number speedNum = (Number) doc.get("averageSpeedBytesPerSec");
        String rawStarted = doc.getString("startedAt");
        String rawCompleted = doc.getString("completedAt");

        return new TransferHistoryRecord(
                doc.getString("id"),
                doc.getString("transferId"),
                doc.getString("peerOrGroupId"),
                doc.getString("peerOrGroupName"),
                Boolean.TRUE.equals(doc.getBoolean("groupTransfer")),
                rawDir != null ? TransferDirection.valueOf(rawDir) : TransferDirection.SEND,
                doc.getString("fileName"),
                sizeNum != null ? sizeNum.longValue() : 0L,
                Boolean.TRUE.equals(doc.getBoolean("zippedFolder")),
                rawStatus != null ? TransferStatus.valueOf(rawStatus) : TransferStatus.COMPLETED,
                doc.getString("localFilePath"),
                doc.getString("sha256Checksum"),
                speedNum != null ? speedNum.doubleValue() : 0.0,
                rawStarted != null ? Instant.parse(rawStarted) : Instant.now(),
                rawCompleted != null ? Instant.parse(rawCompleted) : Instant.now()
        );
    }
}
