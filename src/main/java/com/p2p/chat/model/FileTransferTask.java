package com.p2p.chat.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Snapshot representing an active or recently finished P2P file/folder transfer task.
 */
public record FileTransferTask(
        String transferId,
        String targetId,
        boolean groupTransfer,
        String targetDisplayName,
        TransferDirection direction,
        String sourceOrTargetPath,
        String fileName,
        boolean zippedFolder,
        long totalBytes,
        long transferredBytes,
        String sha256Checksum,
        TransferStatus status,
        double speedBytesPerSec,
        long etaSeconds,
        int retryCount,
        String errorMessage,
        Instant createdAt,
        Instant updatedAt
) {
    public FileTransferTask {
        Objects.requireNonNull(transferId, "transferId must not be null");
        Objects.requireNonNull(fileName, "fileName must not be null");
        if (status == null) {
            status = TransferStatus.QUEUED;
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }

    public double progress() {
        if (totalBytes <= 0) {
            return status == TransferStatus.COMPLETED ? 1.0 : 0.0;
        }
        return Math.min(1.0, (double) transferredBytes / totalBytes);
    }
}
