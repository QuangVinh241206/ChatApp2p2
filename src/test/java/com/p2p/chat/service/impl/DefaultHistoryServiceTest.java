package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.service.FileTransferService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultHistoryServiceTest {

    @Test
    void recordsTerminalTransfersFromEventBusAndSupportsSearchFilterAndDelete() throws Exception {
        AppEventBus bus = new AppEventBus();
        DefaultHistoryService history = new DefaultHistoryService(null, bus, null);

        Instant t0 = Instant.now().minusSeconds(10);
        // Non-terminal event must NOT be recorded
        bus.publish(new AppEvent.TransferUpdatedEvent(task("tx-1", "report.pdf", "Alice",
                TransferDirection.SEND, TransferStatus.TRANSFERRING, "/tmp/report.pdf", t0)));
        assertTrue(history.queryHistory(null, null, null, 20).get(5, TimeUnit.SECONDS).isEmpty());

        // Terminal events ARE recorded (and deduplicated by transferId + direction)
        bus.publish(new AppEvent.TransferUpdatedEvent(task("tx-1", "report.pdf", "Alice",
                TransferDirection.SEND, TransferStatus.COMPLETED, "/tmp/report.pdf", t0)));
        bus.publish(new AppEvent.TransferUpdatedEvent(task("tx-1", "report.pdf", "Alice",
                TransferDirection.SEND, TransferStatus.COMPLETED, "/tmp/report.pdf", t0)));
        bus.publish(new AppEvent.TransferUpdatedEvent(task("tx-2", "backup.zip", "Bob",
                TransferDirection.RECEIVE, TransferStatus.FAILED, "/tmp/backup.zip", t0.plusSeconds(2))));

        List<TransferHistoryRecord> all = history.queryHistory(null, null, null, 20).get(5, TimeUnit.SECONDS);
        assertEquals(2, all.size());

        List<TransferHistoryRecord> byKeyword = history.queryHistory("report", null, null, 20).get(5, TimeUnit.SECONDS);
        assertEquals(1, byKeyword.size());
        assertEquals("report.pdf", byKeyword.getFirst().fileName());

        List<TransferHistoryRecord> failedReceives = history
                .queryHistory(null, TransferDirection.RECEIVE, TransferStatus.FAILED, 20)
                .get(5, TimeUnit.SECONDS);
        assertEquals(1, failedReceives.size());
        assertEquals("backup.zip", failedReceives.getFirst().fileName());

        history.deleteRecord(byKeyword.getFirst().id()).get(5, TimeUnit.SECONDS);
        assertEquals(1, history.queryHistory(null, null, null, 20).get(5, TimeUnit.SECONDS).size());

        history.clearAllHistory().get(5, TimeUnit.SECONDS);
        assertTrue(history.queryHistory(null, null, null, 20).get(5, TimeUnit.SECONDS).isEmpty());
    }

    @Test
    void retryFailedTransferReEnqueuesOutboundSend(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("retry-me.txt");
        Files.writeString(file, "retry payload");

        AtomicReference<String> retriedTarget = new AtomicReference<>();
        AtomicReference<List<Path>> retriedPaths = new AtomicReference<>();
        FileTransferService mockTransfer = new FileTransferService() {
            @Override
            public CompletableFuture<List<FileTransferTask>> sendPaths(String targetId, boolean isGroup, List<Path> paths) {
                retriedTarget.set(targetId);
                retriedPaths.set(paths);
                return CompletableFuture.completedFuture(List.of(
                        task("tx-retry", file.getFileName().toString(), targetId,
                                TransferDirection.SEND, TransferStatus.QUEUED, file.toString(), Instant.now())
                ));
            }

            @Override
            public CompletableFuture<Void> pauseTransfer(String transferId) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> resumeTransfer(String transferId) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> cancelTransfer(String transferId) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public List<FileTransferTask> getActiveTransfers() {
                return List.of();
            }

            @Override
            public Optional<SwarmChunkSnapshot> getSwarmSnapshot(String transferId) {
                return Optional.empty();
            }
        };

        AppEventBus bus = new AppEventBus();
        DefaultHistoryService history = new DefaultHistoryService(null, bus, mockTransfer);

        bus.publish(new AppEvent.TransferUpdatedEvent(task("tx-fail", "retry-me.txt", "Bob",
                TransferDirection.SEND, TransferStatus.FAILED, file.toAbsolutePath().toString(), Instant.now())));

        TransferHistoryRecord failedRecord = history.queryHistory("retry-me", null, TransferStatus.FAILED, 10)
                .get(5, TimeUnit.SECONDS).getFirst();

        List<FileTransferTask> retried = history.retryFailedTransfer(failedRecord.id()).get(5, TimeUnit.SECONDS);
        assertEquals(1, retried.size());
        assertEquals("peer-bob", retriedTarget.get());
        assertNotNull(retriedPaths.get());
        assertEquals(file.toAbsolutePath(), retriedPaths.get().getFirst());
    }

    private static FileTransferTask task(
            String transferId,
            String fileName,
            String peerName,
            TransferDirection dir,
            TransferStatus status,
            String path,
            Instant createdAt
    ) {
        return new FileTransferTask(
                transferId,
                "peer-" + peerName.toLowerCase(),
                false,
                peerName,
                dir,
                path,
                fileName,
                false,
                1024L,
                status == TransferStatus.COMPLETED ? 1024L : 512L,
                "sha256dummy",
                status,
                256.0,
                0L,
                0,
                null,
                createdAt,
                createdAt.plusSeconds(2)
        );
    }
}
