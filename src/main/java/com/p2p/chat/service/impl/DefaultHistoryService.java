package com.p2p.chat.service.impl;

import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.service.HistoryService;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Starter implementation of {@link HistoryService}.
 * TODO [Backend]: Delegate queries and deletions to MongoDB TransferHistoryRepository.
 */
public final class DefaultHistoryService implements HistoryService {

    private final List<TransferHistoryRecord> inMemoryFallback = new CopyOnWriteArrayList<>();

    @Override
    public CompletableFuture<List<TransferHistoryRecord>> queryHistory(
            String keyword,
            TransferDirection direction,
            TransferStatus status,
            int limit
    ) {
        return CompletableFuture.supplyAsync(() -> inMemoryFallback.stream()
                .filter(r -> keyword == null || keyword.isBlank()
                        || r.fileName().toLowerCase().contains(keyword.toLowerCase())
                        || r.peerOrGroupName().toLowerCase().contains(keyword.toLowerCase()))
                .filter(r -> direction == null || r.direction() == direction)
                .filter(r -> status == null || r.status() == status)
                .limit(Math.max(1, limit))
                .toList());
    }

    @Override
    public CompletableFuture<Void> deleteRecord(String recordId) {
        return CompletableFuture.runAsync(() ->
                inMemoryFallback.removeIf(r -> r.id() != null && r.id().equals(recordId)));
    }

    @Override
    public CompletableFuture<Void> clearAllHistory() {
        return CompletableFuture.runAsync(inMemoryFallback::clear);
    }
}
