package com.p2p.chat.transfer;

import com.p2p.chat.model.ChunkState;
import com.p2p.chat.model.SwarmChunkSnapshot;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracks per-chunk progress and peer throughput metrics for the Swarm Visualizer UI.
 * TODO [Backend]: Update chunk states atomically as FILE_CHUNK / FILE_CHUNK_ACK frames complete.
 */
public final class SwarmMetricsTracker {

    private final String transferId;
    private final ChunkState[] chunkStates;
    private final Map<String, Double> perPeerSpeed = new ConcurrentHashMap<>();
    private final AtomicLong completedChunks = new AtomicLong(0);
    private volatile double totalSpeedBytesPerSec;
    private volatile long etaSeconds;

    public SwarmMetricsTracker(String transferId, int totalChunks) {
        this.transferId = transferId;
        this.chunkStates = new ChunkState[Math.max(1, totalChunks)];
        Arrays.fill(this.chunkStates, ChunkState.PENDING);
    }

    public synchronized void markChunk(int chunkIndex, ChunkState state) {
        if (chunkIndex < 0 || chunkIndex >= chunkStates.length) {
            return;
        }
        ChunkState previous = chunkStates[chunkIndex];
        if (previous != ChunkState.COMPLETED && state == ChunkState.COMPLETED) {
            completedChunks.incrementAndGet();
        } else if (previous == ChunkState.COMPLETED && state != ChunkState.COMPLETED) {
            completedChunks.decrementAndGet();
        }
        chunkStates[chunkIndex] = state;
    }

    public void updatePeerSpeed(String peerId, double bytesPerSec) {
        perPeerSpeed.put(peerId, bytesPerSec);
        this.totalSpeedBytesPerSec = perPeerSpeed.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    public void setEtaSeconds(long etaSeconds) {
        this.etaSeconds = Math.max(0L, etaSeconds);
    }

    public synchronized SwarmChunkSnapshot snapshot() {
        return new SwarmChunkSnapshot(
                transferId,
                chunkStates.length,
                (int) completedChunks.get(),
                List.of(chunkStates),
                totalSpeedBytesPerSec,
                etaSeconds,
                Map.copyOf(perPeerSpeed)
        );
    }
}
