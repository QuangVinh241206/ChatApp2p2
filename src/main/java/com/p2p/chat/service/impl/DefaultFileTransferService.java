package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.service.FileTransferService;
import com.p2p.chat.transfer.OnTheFlyZipper;
import com.p2p.chat.transfer.SwarmMetricsTracker;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starter implementation of {@link FileTransferService}.
 * TODO [Backend]: Wire ChunkTransferEngine, P2P TCP data sockets, Pause/Resume checkpoints,
 * Auto-Recovery retries, and MongoDB history logging.
 */
public final class DefaultFileTransferService implements FileTransferService {

    private final AppConfig config;
    private final AppEventBus eventBus;
    private final Map<String, FileTransferTask> activeTasks = new ConcurrentHashMap<>();
    private final Map<String, SwarmMetricsTracker> swarmTrackers = new ConcurrentHashMap<>();

    public DefaultFileTransferService(AppConfig config, AppEventBus eventBus) {
        this.config = config;
        this.eventBus = eventBus;
    }

    @Override
    public CompletableFuture<List<FileTransferTask>> sendPaths(String targetId, boolean isGroup, List<Path> paths) {
        return CompletableFuture.supplyAsync(() -> {
            List<FileTransferTask> created = new ArrayList<>();
            for (Path path : paths) {
                if (!Files.exists(path)) {
                    continue;
                }
                boolean isDir = Files.isDirectory(path);
                String transferId = UUID.randomUUID().toString();
                String displayName = isDir ? path.getFileName() + ".zip" : path.getFileName().toString();

                Path effectivePath = path;
                long size = 0L;
                if (isDir) {
                    try {
                        Files.createDirectories(config.getTempDir());
                        Path zipOut = config.getTempDir().resolve(transferId + "-" + displayName);
                        try (OutputStream os = Files.newOutputStream(zipOut)) {
                            OnTheFlyZipper.zipDirectory(path, os);
                        }
                        effectivePath = zipOut;
                        size = Files.size(zipOut);
                    } catch (IOException e) {
                        throw new IllegalStateException("Failed to zip directory " + path, e);
                    }
                } else {
                    try {
                        size = Files.size(path);
                    } catch (IOException ignored) {
                    }
                }

                int totalChunks = (int) Math.max(1, (size + config.getChunkSizeBytes() - 1) / config.getChunkSizeBytes());
                swarmTrackers.put(transferId, new SwarmMetricsTracker(transferId, totalChunks));

                FileTransferTask task = new FileTransferTask(
                        transferId,
                        targetId,
                        isGroup,
                        targetId,
                        TransferDirection.SEND,
                        effectivePath.toAbsolutePath().toString(),
                        displayName,
                        isDir,
                        size,
                        0L,
                        null,
                        TransferStatus.QUEUED,
                        0.0,
                        0L,
                        0,
                        null,
                        Instant.now(),
                        Instant.now()
                );
                activeTasks.put(transferId, task);
                eventBus.publish(new AppEvent.TransferUpdatedEvent(task));
                created.add(task);
            }
            return created;
        });
    }

    @Override
    public CompletableFuture<Void> pauseTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> updateStatus(transferId, TransferStatus.PAUSED));
    }

    @Override
    public CompletableFuture<Void> resumeTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> updateStatus(transferId, TransferStatus.TRANSFERRING));
    }

    @Override
    public CompletableFuture<Void> cancelTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> updateStatus(transferId, TransferStatus.CANCELLED));
    }

    @Override
    public List<FileTransferTask> getActiveTransfers() {
        return List.copyOf(activeTasks.values());
    }

    @Override
    public Optional<SwarmChunkSnapshot> getSwarmSnapshot(String transferId) {
        SwarmMetricsTracker tracker = swarmTrackers.get(transferId);
        return tracker == null ? Optional.empty() : Optional.of(tracker.snapshot());
    }

    private void updateStatus(String transferId, TransferStatus status) {
        FileTransferTask existing = activeTasks.get(transferId);
        if (existing == null) {
            return;
        }
        FileTransferTask updated = new FileTransferTask(
                existing.transferId(),
                existing.targetId(),
                existing.groupTransfer(),
                existing.targetDisplayName(),
                existing.direction(),
                existing.sourceOrTargetPath(),
                existing.fileName(),
                existing.zippedFolder(),
                existing.totalBytes(),
                existing.transferredBytes(),
                existing.sha256Checksum(),
                status,
                existing.speedBytesPerSec(),
                existing.etaSeconds(),
                existing.retryCount(),
                existing.errorMessage(),
                existing.createdAt(),
                Instant.now()
        );
        activeTasks.put(transferId, updated);
        eventBus.publish(new AppEvent.TransferUpdatedEvent(updated));
    }
}
