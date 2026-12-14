package com.p2p.chat.storage;

import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;

import java.util.List;

/**
 * Persistence contract for file transfer history and resume checkpoints in MongoDB.
 * TODO [Backend]: Implement MongoCollection<Document> queries and indexing on {@code transfer_history}.
 */
public interface TransferHistoryRepository {

    void save(TransferHistoryRecord record);

    List<TransferHistoryRecord> search(String keyword, TransferDirection direction, TransferStatus status, int limit);

    void deleteById(String id);

    void clearAll();
}
