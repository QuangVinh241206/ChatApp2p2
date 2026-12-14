package com.p2p.chat.model;

/**
 * Per-chunk status used by the Swarm Visualizer to render live transfer grids.
 */
public enum ChunkState {
    PENDING,
    ACTIVE,
    COMPLETED,
    FAILED
}
