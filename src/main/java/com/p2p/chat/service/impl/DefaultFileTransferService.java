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
 * Concrete Phase 2/3 implementation of {@link FileTransferService} backed by {@link ChunkTransferEngine}.
 * Supports both 1-to-1 peer transfers and multi-peer group fan-out via {@link DefaultGroupService}.
 */
public final class DefaultFileTransferService implements FileTransferService, AutoCloseable {

    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("file-transfer-api").start(task);

    private final ChunkTransferEngine engine;
    private final DefaultGroupService groupService;

    public DefaultFileTransferService(ChunkTransferEngine engine) {
        this(engine, null);
    }

    public DefaultFileTransferService(ChunkTransferEngine engine, DefaultGroupService groupService) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.groupService = groupService;
    }

    @Override
    public CompletableFuture<List<FileTransferTask>> sendPaths(String targetId, boolean isGroup, List<Path> paths) {
        return CompletableFuture.supplyAsync(() -> {
            List<FileTransferTask> created = new ArrayList<>();
            if (paths == null || paths.isEmpty()) {
                return created;
            }
            List<String> recipientPeerIds;
            if (isGroup) {
                if (groupService == null) {
                    throw new IllegalStateException("Group service is not configured for group file transfers");
                }
                recipientPeerIds = groupService.getRemoteMemberPeerIds(targetId);
                if (recipientPeerIds.isEmpty()) {
                    throw new IllegalArgumentException("Group has no remote members or does not exist: " + targetId);
                }
            } else {
                recipientPeerIds = List.of(targetId);
            }

            for (Path path : paths) {
                if (path == null || !Files.exists(path)) {
                    continue;
                }
                for (String peerId : recipientPeerIds) {
                    created.add(engine.startSend(peerId, isGroup, path));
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
