package com.p2p.chat.model;

import java.time.Instant;

/**
 * Persistent transfer history entry stored in MongoDB.
 */
public record TransferHistoryRecord(
        String id,
        String transferId,
        String peerOrGroupId,
        String peerOrGroupName,
        boolean groupTransfer,
        TransferDirection direction,
        String fileName,
        long fileSizeBytes,
        boolean zippedFolder,
        TransferStatus status,
        String localFilePath,
        String sha256Checksum,
        double averageSpeedBytesPerSec,
        Instant startedAt,
        Instant completedAt
) {
}
