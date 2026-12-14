package com.p2p.chat.service;

import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.SwarmChunkSnapshot;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Core P2P file transfer service:
 * supports single/batch files, drag-and-drop directory on-the-fly zipping,
 * pause/resume/cancel, auto-recovery, and Swarm Visualizer snapshots.
 */
public interface FileTransferService {

    /**
     * Enqueues files or directories for transfer. Directories are compressed on-the-fly.
     */
    CompletableFuture<List<FileTransferTask>> sendPaths(String targetId, boolean isGroup, List<Path> paths);

    CompletableFuture<Void> pauseTransfer(String transferId);

    CompletableFuture<Void> resumeTransfer(String transferId);

    CompletableFuture<Void> cancelTransfer(String transferId);

    List<FileTransferTask> getActiveTransfers();

    Optional<SwarmChunkSnapshot> getSwarmSnapshot(String transferId);
}
