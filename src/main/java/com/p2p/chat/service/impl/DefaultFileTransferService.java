package com.p2p.chat.service.impl;

import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.service.FileTransferService;
import com.p2p.chat.transfer.ChunkTransferEngine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Concrete Phase 2 implementation of {@link FileTransferService} backed by {@link ChunkTransferEngine}.
 */
public final class DefaultFileTransferService implements FileTransferService, AutoCloseable {

    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("file-transfer-api").start(task);

    private final ChunkTransferEngine engine;

    public DefaultFileTransferService(ChunkTransferEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine");
    }

    @Override
    public CompletableFuture<List<FileTransferTask>> sendPaths(String targetId, boolean isGroup, List<Path> paths) {
        return CompletableFuture.supplyAsync(() -> {
            List<FileTransferTask> created = new ArrayList<>();
            if (paths == null || paths.isEmpty()) {
                return created;
            }
            for (Path path : paths) {
                if (path != null && Files.exists(path)) {
                    created.add(engine.startSend(targetId, isGroup, path));
                }
            }
            return created;
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> pauseTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> engine.pause(transferId), VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> resumeTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> engine.resume(transferId), VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> cancelTransfer(String transferId) {
        return CompletableFuture.runAsync(() -> engine.cancel(transferId), VIRTUAL);
    }

    @Override
    public List<FileTransferTask> getActiveTransfers() {
        return engine.getActiveTransfers();
    }

    @Override
    public Optional<SwarmChunkSnapshot> getSwarmSnapshot(String transferId) {
        return engine.getSwarmSnapshot(transferId);
    }

    @Override
    public void close() {
        engine.close();
    }
}
