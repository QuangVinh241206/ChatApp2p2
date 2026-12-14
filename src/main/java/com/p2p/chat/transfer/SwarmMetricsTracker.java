package com.p2p.chat.transfer;

import com.p2p.chat.model.ChunkState;
import com.p2p.chat.model.SwarmChunkSnapshot;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracks per-chunk state and sliding-window peer throughput metrics for the Swarm Visualizer UI.
 */
public final class SwarmMetricsTracker {

    private static final long SPEED_WINDOW_MS = 1_500L;

    private final String transferId;
    private final long totalBytes;
    private final ChunkState[] chunkStates;
    private final AtomicInteger completedChunks = new AtomicInteger(0);
    private final AtomicLong transferredBytes = new AtomicLong(0L);
    private final Map<String, PeerWindow> peerWindows = new ConcurrentHashMap<>();

    private record ByteSample(long timestampMs, long bytes) {
    }

    private static final class PeerWindow {
        final Deque<ByteSample> samples = new ArrayDeque<>();
        long windowBytes = 0L;

        synchronized void record(long nowMs, long bytes) {
            samples.addLast(new ByteSample(nowMs, bytes));
            windowBytes += bytes;
            prune(nowMs);
        }

        synchronized double bytesPerSec(long nowMs) {
            prune(nowMs);
            if (windowBytes <= 0 || samples.isEmpty()) {
                return 0.0;
            }
            long spanMs = Math.max(250L, nowMs - samples.peekFirst().timestampMs());
            return (windowBytes * 1_000.0) / spanMs;
        }

        private void prune(long nowMs) {
            long cutoff = nowMs - SPEED_WINDOW_MS;
            while (!samples.isEmpty() && samples.peekFirst().timestampMs() < cutoff) {
                windowBytes -= samples.removeFirst().bytes();
            }
        }
    }

    public SwarmMetricsTracker(String transferId, int totalChunks) {
        this(transferId, totalChunks, 0L);
    }

    public SwarmMetricsTracker(String transferId, int totalChunks, long totalBytes) {
        this.transferId = transferId;
        this.totalBytes = Math.max(0L, totalBytes);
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

    /**
     * Marks a chunk as completed and records its byte contribution towards the peer's live speed.
     */
    public void recordChunkCompleted(int chunkIndex, String peerId, long chunkBytes) {
        boolean newlyCompleted;
        synchronized (this) {
            if (chunkIndex < 0 || chunkIndex >= chunkStates.length) {
                return;
            }
            newlyCompleted = chunkStates[chunkIndex] != ChunkState.COMPLETED;
            chunkStates[chunkIndex] = ChunkState.COMPLETED;
            if (newlyCompleted) {
                completedChunks.incrementAndGet();
            }
        }
        if (newlyCompleted && chunkBytes > 0) {
            transferredBytes.addAndGet(chunkBytes);
            if (peerId != null && !peerId.isBlank()) {
                peerWindows.computeIfAbsent(peerId, ignored -> new PeerWindow())
                        .record(System.currentTimeMillis(), chunkBytes);
            }
        }
    }

    /**
     * Restores already-completed chunks from a resume checkpoint without distorting live throughput.
     */
    public synchronized void restoreCompletedChunks(BitSet completed, long restoredBytes) {
        if (completed == null) {
            return;
        }
        int restoredCount = 0;
        for (int i = completed.nextSetBit(0); i >= 0 && i < chunkStates.length; i = completed.nextSetBit(i + 1)) {
            chunkStates[i] = ChunkState.COMPLETED;
            restoredCount++;
        }
        completedChunks.set(restoredCount);
        transferredBytes.set(Math.min(totalBytes > 0 ? totalBytes : restoredBytes, Math.max(0L, restoredBytes)));
    }

    /**
     * Resets in-flight chunks back to {@link ChunkState#PENDING} when pausing or entering auto-recovery.
     */
    public synchronized void resetInFlightToPending() {
        for (int i = 0; i < chunkStates.length; i++) {
            if (chunkStates[i] == ChunkState.ACTIVE || chunkStates[i] == ChunkState.FAILED) {
                chunkStates[i] = ChunkState.PENDING;
            }
        }
    }

    public long getTransferredBytes() {
        return transferredBytes.get();
    }

    public int getCompletedChunks() {
        return completedChunks.get();
    }

    public int getTotalChunks() {
        return chunkStates.length;
    }

    public SwarmChunkSnapshot snapshot() {
        long now = System.currentTimeMillis();
        Map<String, Double> speeds = new HashMap<>();
        double totalSpeed = 0.0;
        for (Map.Entry<String, PeerWindow> entry : peerWindows.entrySet()) {
            double speed = entry.getValue().bytesPerSec(now);
            if (speed > 0.0) {
                speeds.put(entry.getKey(), speed);
                totalSpeed += speed;
            }
        }

        long remaining = Math.max(0L, totalBytes - transferredBytes.get());
        long eta = (totalSpeed > 1.0 && remaining > 0) ? (long) Math.ceil(remaining / totalSpeed) : 0L;

        List<ChunkState> statesCopy;
        int completed;
        synchronized (this) {
            statesCopy = List.of(chunkStates);
            completed = completedChunks.get();
        }
        return new SwarmChunkSnapshot(
                transferId,
                chunkStates.length,
                completed,
                statesCopy,
                totalSpeed,
                eta,
                Map.copyOf(speeds)
        );
    }
}
