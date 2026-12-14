package com.p2p.chat.storage;

import com.p2p.chat.transfer.TransferCheckpoint;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for resumable P2P transfer checkpoints in MongoDB ({@code transfer_checkpoints}).
 */
public interface TransferCheckpointRepository {

    void upsert(TransferCheckpoint checkpoint);

    Optional<TransferCheckpoint> findByTransferId(String transferId);

    List<TransferCheckpoint> findAll();

    void deleteByTransferId(String transferId);
}
