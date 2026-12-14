package com.p2p.chat.service;

import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Queries and manages file transfer history persisted in MongoDB.
 */
public interface HistoryService {

    CompletableFuture<List<TransferHistoryRecord>> queryHistory(
            String keyword,
            TransferDirection direction,
            TransferStatus status,
            int limit
    );

    CompletableFuture<Void> deleteRecord(String recordId);

    CompletableFuture<Void> clearAllHistory();
}
