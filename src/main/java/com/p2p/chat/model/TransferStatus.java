package com.p2p.chat.model;

/**
 * Lifecycle states of a P2P file or zipped-folder transfer.
 */
public enum TransferStatus {
    QUEUED,
    ZIPPING,
    TRANSFERRING,
    PAUSED,
    RECOVERING,
    COMPLETED,
    FAILED,
    CANCELLED
}
