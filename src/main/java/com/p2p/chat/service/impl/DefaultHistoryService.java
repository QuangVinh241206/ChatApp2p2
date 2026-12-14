package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.service.FileTransferService;
import com.p2p.chat.service.HistoryService;
import com.p2p.chat.storage.TransferHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

/**
 * Concrete Phase 4 implementation of {@link HistoryService}.
 * <ul>
 *   <li>Subscribes to {@link AppEvent.TransferUpdatedEvent} and automatically persists terminal transfers
 *       ({@code COMPLETED}, {@code FAILED}, {@code CANCELLED}) to MongoDB via {@link TransferHistoryRepository}.</li>
 *   <li>Falls back transparently to an in-memory cache when MongoDB is offline.</li>
 *   <li>Supports keyword search, direction/status filters, deletion, clearAll, and retrying failed sends.</li>
 * </ul>
 */
public final class DefaultHistoryService implements HistoryService {

    private static final Logger log = LoggerFactory.getLogger(DefaultHistoryService.class);
    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("p2p-history-task").start(task);

    private final TransferHistoryRepository repository;
    private final FileTransferService fileTransferService;
    private final List<TransferHistoryRecord> inMemoryFallback = new CopyOnWriteArrayList<>();
    private final Set<String> recordedTransferIds = ConcurrentHashMap.newKeySet();

    public DefaultHistoryService() {
        this(null, null, null);
    }

    public DefaultHistoryService(
            TransferHistoryRepository repository,
            AppEventBus eventBus,
            FileTransferService fileTransferService
    ) {
        this.repository = repository;
        this.fileTransferService = fileTransferService;
        if (eventBus != null) {
            eventBus.subscribe(AppEvent.TransferUpdatedEvent.class, this::onTransferUpdated);
        }
    }

    private void onTransferUpdated(AppEvent.TransferUpdatedEvent event) {
        FileTransferTask task = event.task();
        if (task == null || !isTerminal(task.status())) {
            return;
        }
        String key = task.transferId() + ":" + task.direction();
        if (!recordedTransferIds.add(key)) {
            return;
        }

        Instant startedAt = task.createdAt() != null ? task.createdAt() : Instant.now();
        Instant completedAt = task.updatedAt() != null ? task.updatedAt() : Instant.now();
        double elapsedSeconds = Math.max(0.001, Duration.between(startedAt, completedAt).toMillis() / 1000.0);
        double avgSpeed = task.status() == TransferStatus.COMPLETED
                ? task.totalBytes() / elapsedSeconds
                : task.speedBytesPerSec();

        TransferHistoryRecord record = new TransferHistoryRecord(
                UUID.randomUUID().toString(),
                task.transferId(),
                task.targetId(),
                task.targetDisplayName() != null ? task.targetDisplayName() : task.targetId(),
                task.groupTransfer(),
                task.direction(),
                task.fileName(),
                task.totalBytes(),
                task.zippedFolder(),
                task.status(),
                task.sourceOrTargetPath(),
                task.sha256Checksum(),
                avgSpeed,
                startedAt,
                completedAt
        );
        recordHistory(record);
    }

    public void recordHistory(TransferHistoryRecord record) {
        Objects.requireNonNull(record, "record");
        inMemoryFallback.removeIf(r -> r.id() != null && r.id().equals(record.id()));
        inMemoryFallback.add(record);
        if (repository != null) {
            repository.save(record);
        }
    }

    @Override
    public CompletableFuture<List<TransferHistoryRecord>> queryHistory(
            String keyword,
            TransferDirection direction,
            TransferStatus status,
            int limit
    ) {
        return CompletableFuture.supplyAsync(() -> {
            int safeLimit = Math.max(1, limit);
            if (repository != null) {
                List<TransferHistoryRecord> fromDb = repository.search(keyword, direction, status, safeLimit);
                if (!fromDb.isEmpty()) {
                    return fromDb;
                }
            }
            return inMemoryFallback.stream()
                    .filter(r -> keyword == null || keyword.isBlank()
                            || containsIgnoreCase(r.fileName(), keyword)
                            || containsIgnoreCase(r.peerOrGroupName(), keyword))
                    .filter(r -> direction == null || r.direction() == direction)
                    .filter(r -> status == null || r.status() == status)
                    .sorted(Comparator.comparing(TransferHistoryRecord::startedAt,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(safeLimit)
                    .toList();
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> deleteRecord(String recordId) {
        return CompletableFuture.runAsync(() -> {
            inMemoryFallback.removeIf(r -> r.id() != null && r.id().equals(recordId));
            if (repository != null) {
                repository.deleteById(recordId);
            }
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> clearAllHistory() {
        return CompletableFuture.runAsync(() -> {
            inMemoryFallback.clear();
            recordedTransferIds.clear();
            if (repository != null) {
                repository.clearAll();
            }
        }, VIRTUAL);
    }

    /**
     * Retries a previously failed or cancelled outbound transfer using its saved source path.
     */
    public CompletableFuture<List<FileTransferTask>> retryFailedTransfer(String recordId) {
        return CompletableFuture.supplyAsync(() -> {
            if (fileTransferService == null) {
                throw new IllegalStateException("FileTransferService is not wired for retry");
            }
            TransferHistoryRecord record = findRecord(recordId)
                    .orElseThrow(() -> new IllegalArgumentException("History record not found: " + recordId));
            if (record.direction() != TransferDirection.SEND) {
                throw new IllegalStateException("Only outbound SEND transfers can be retried from history");
            }
            if (record.localFilePath() == null || record.localFilePath().isBlank()) {
                throw new IllegalStateException("Original source file path is missing for record " + recordId);
            }
            Path sourcePath = Path.of(record.localFilePath());
            if (!Files.exists(sourcePath)) {
                throw new IllegalStateException("Original source file no longer exists: " + sourcePath);
            }
            log.info("Retrying failed transfer '{}' to {}", record.fileName(), record.peerOrGroupName());
            return fileTransferService.sendPaths(record.peerOrGroupId(), record.groupTransfer(), List.of(sourcePath)).join();
        }, VIRTUAL);
    }

    private Optional<TransferHistoryRecord> findRecord(String recordId) {
        Optional<TransferHistoryRecord> local = inMemoryFallback.stream()
                .filter(r -> recordId != null && recordId.equals(r.id()))
                .findFirst();
        if (local.isPresent()) {
            return local;
        }
        if (repository != null) {
            return repository.search(null, null, null, 200).stream()
                    .filter(r -> recordId != null && recordId.equals(r.id()))
                    .findFirst();
        }
        return Optional.empty();
    }

    private static boolean isTerminal(TransferStatus status) {
        return status == TransferStatus.COMPLETED
                || status == TransferStatus.FAILED
                || status == TransferStatus.CANCELLED;
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase().contains(needle.trim().toLowerCase());
    }
}
