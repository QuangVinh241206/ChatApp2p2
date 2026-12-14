package com.p2p.chat.model;

import java.util.List;
import java.util.Map;

/**
 * Real-time chunk & throughput snapshot consumed by the Swarm Visualizer UI.
 */
public record SwarmChunkSnapshot(
        String transferId,
        int totalChunks,
        int completedChunks,
        List<ChunkState> chunkStates,
        double totalSpeedBytesPerSec,
        long etaSeconds,
        Map<String, Double> perPeerSpeedBytesPerSec
) {
    public SwarmChunkSnapshot {
        chunkStates = chunkStates == null ? List.of() : List.copyOf(chunkStates);
        perPeerSpeedBytesPerSec = perPeerSpeedBytesPerSec == null ? Map.of() : Map.copyOf(perPeerSpeedBytesPerSec);
    }

    public double progressRatio() {
        if (totalChunks <= 0) {
            return 0.0;
        }
        return Math.min(1.0, (double) completedChunks / totalChunks);
    }
}
