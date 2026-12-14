package com.p2p.chat.transfer;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.network.tcp.TcpControlServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkTransferEngineTest {

    private final List<TestPeer> peers = new ArrayList<>();

    private record TestPeer(
            String id,
            LocalIdentity identity,
            AppEventBus eventBus,
            PeerDirectory directory,
            PeerConnectionManager connections,
            TcpControlServer server,
            TransferCheckpointStore checkpoints,
            ChunkTransferEngine engine,
            Path downloadDir,
            Path tempDir,
            int port,
            BlockingQueue<FileTransferTask> taskEvents,
            BlockingQueue<SwarmChunkSnapshot> swarmEvents
    ) {
        void close() {
            engine.close();
            connections.close();
            server.stop();
        }
    }

    private TestPeer startPeer(String id, String name, Path root, int chunkSize, boolean autoUnzip) throws IOException {
        Path downloadDir = Files.createDirectories(root.resolve(id + "-downloads"));
        Path tempDir = Files.createDirectories(root.resolve(id + "-temp"));

        ChunkTransferEngine.Options options = new ChunkTransferEngine.Options(
                chunkSize, 4, 4, 150, downloadDir, tempDir, autoUnzip);

        AppEventBus bus = new AppEventBus();
        BlockingQueue<FileTransferTask> taskEvents = new LinkedBlockingQueue<>();
        BlockingQueue<SwarmChunkSnapshot> swarmEvents = new LinkedBlockingQueue<>();
        bus.subscribe(AppEvent.TransferUpdatedEvent.class, e -> taskEvents.add(e.task()));
        bus.subscribe(AppEvent.SwarmSnapshotEvent.class, e -> swarmEvents.add(e.snapshot()));

        LocalIdentity identity = new LocalIdentity(id, name, "127.0.0.1", 0, 0);
        PeerDirectory directory = new PeerDirectory(
                p -> bus.publish(new AppEvent.PeerDiscoveredEvent(p)),
                lost -> bus.publish(new AppEvent.PeerLostEvent(lost))
        );
        PeerConnectionManager connMgr = new PeerConnectionManager(identity, directory, 2_000, 3_000);
        connMgr.start();
        TcpControlServer server = new TcpControlServer(0, connMgr);
        int port = server.start();
        identity.updateBoundPorts(port, port + 1);

        TransferCheckpointStore cpStore = new TransferCheckpointStore(tempDir, null);
        ChunkTransferEngine engine = new ChunkTransferEngine(options, bus, connMgr, directory, cpStore);

        TestPeer peer = new TestPeer(id, identity, bus, directory, connMgr, server, cpStore, engine,
                downloadDir, tempDir, port, taskEvents, swarmEvents);
        peers.add(peer);
        return peer;
    }

    @AfterEach
    void tearDown() {
        peers.forEach(TestPeer::close);
    }

    @Test
    void transfersMultiChunkBinaryFileWithSha256Verification(@TempDir Path tempDir) throws Exception {
        TestPeer alice = startPeer("alice", "Alice", tempDir, 16 * 1024, false);
        TestPeer bob = startPeer("bob", "Bob", tempDir, 16 * 1024, false);
        alice.connections().connect("127.0.0.1", bob.port());

        byte[] content = new byte[200 * 1024 + 777];
        new Random(42).nextBytes(content);
        Path sourceFile = tempDir.resolve("sample-payload.bin");
        Files.write(sourceFile, content);

        FileTransferTask started = alice.engine().startSend("bob", false, sourceFile);

        FileTransferTask aliceDone = awaitTask(alice.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.COMPLETED);
        FileTransferTask bobDone = awaitTask(bob.taskEvents(),
                t -> t.transferId().equals(started.transferId())
                        && t.direction() == TransferDirection.RECEIVE
                        && t.status() == TransferStatus.COMPLETED);

        Path receivedFile = Path.of(bobDone.sourceOrTargetPath());
        assertTrue(Files.exists(receivedFile));
        assertArrayEquals(content, Files.readAllBytes(receivedFile));
        assertEquals(aliceDone.sha256Checksum(), ChunkTransferEngine.computeSha256(receivedFile));
    }

    @Test
    void transfersDirectoryOnTheFlyZippedAndAutoUnzipsAtReceiver(@TempDir Path tempDir) throws Exception {
        TestPeer alice = startPeer("alice", "Alice", tempDir, 8 * 1024, false);
        TestPeer bob = startPeer("bob", "Bob", tempDir, 8 * 1024, true);
        alice.connections().connect("127.0.0.1", bob.port());

        Path folder = Files.createDirectory(tempDir.resolve("design-assets"));
        Files.writeString(folder.resolve("index.txt"), "root file");
        Path sub = Files.createDirectory(folder.resolve("icons"));
        Files.writeString(sub.resolve("logo.svg"), "<svg>ok</svg>");

        FileTransferTask started = alice.engine().startSend("bob", false, folder);

        awaitTask(alice.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.COMPLETED);
        FileTransferTask bobDone = awaitTask(bob.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.COMPLETED);

        Path extractedDir = Path.of(bobDone.sourceOrTargetPath());
        assertTrue(Files.isDirectory(extractedDir));
        assertEquals("root file", Files.readString(extractedDir.resolve("design-assets/index.txt")));
        assertEquals("<svg>ok</svg>", Files.readString(extractedDir.resolve("design-assets/icons/logo.svg")));
    }

    @Test
    void resumesFromExistingReceiverCheckpointWithoutResendingCompletedChunks(@TempDir Path tempDir) throws Exception {
        int chunkSize = 8 * 1024;
        TestPeer alice = startPeer("alice", "Alice", tempDir, chunkSize, false);
        TestPeer bob = startPeer("bob", "Bob", tempDir, chunkSize, false);
        alice.connections().connect("127.0.0.1", bob.port());

        byte[] content = new byte[chunkSize * 10 + 123];
        new Random(99).nextBytes(content);
        Path sourceFile = tempDir.resolve("resumable.dat");
        Files.write(sourceFile, content);
        String sha256 = ChunkTransferEngine.computeSha256(sourceFile);

        // Pre-populate Bob's partial .part file and checkpoint with the first 5 chunks
        String transferId = "resume-tx-001";
        Path partFile = bob.tempDir().resolve(transferId + ".part");
        try (FileChannel ch = FileChannel.open(partFile,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            ch.write(ByteBuffer.wrap(content, 0, chunkSize * 5), 0);
        }
        BitSet preCompleted = new BitSet();
        preCompleted.set(0, 5);
        bob.checkpoints().save(new TransferCheckpoint(
                transferId,
                "resumable.dat",
                content.length,
                chunkSize,
                11,
                sha256,
                false,
                partFile.toAbsolutePath().toString(),
                TransferCheckpoint.encodeBitSet(preCompleted),
                Instant.now()
        ));

        alice.engine().startSendWithId(transferId, "bob", false, sourceFile);

        awaitTask(alice.taskEvents(),
                t -> t.transferId().equals(transferId) && t.status() == TransferStatus.COMPLETED);
        FileTransferTask bobDone = awaitTask(bob.taskEvents(),
                t -> t.transferId().equals(transferId) && t.status() == TransferStatus.COMPLETED);

        assertArrayEquals(content, Files.readAllBytes(Path.of(bobDone.sourceOrTargetPath())));
        assertTrue(bob.checkpoints().load(transferId).isEmpty(), "checkpoint must be cleaned up on completion");
    }

    @Test
    void pauseAndResumeCompletesTransferAndPublishesSwarmSnapshot(@TempDir Path tempDir) throws Exception {
        TestPeer alice = startPeer("alice", "Alice", tempDir, 4 * 1024, false);
        TestPeer bob = startPeer("bob", "Bob", tempDir, 4 * 1024, false);
        alice.connections().connect("127.0.0.1", bob.port());

        byte[] content = new byte[4 * 1024 * 64];
        new Random(7).nextBytes(content);
        Path sourceFile = tempDir.resolve("pausable.bin");
        Files.write(sourceFile, content);

        FileTransferTask started = alice.engine().startSend("bob", false, sourceFile);
        alice.engine().pause(started.transferId());

        awaitTask(alice.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.PAUSED);

        alice.engine().resume(started.transferId());

        awaitTask(alice.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.COMPLETED);
        FileTransferTask bobDone = awaitTask(bob.taskEvents(),
                t -> t.transferId().equals(started.transferId()) && t.status() == TransferStatus.COMPLETED);

        assertArrayEquals(content, Files.readAllBytes(Path.of(bobDone.sourceOrTargetPath())));
        SwarmChunkSnapshot snap = alice.engine().getSwarmSnapshot(started.transferId()).orElseThrow();
        assertEquals(snap.totalChunks(), snap.completedChunks());
        assertEquals(1.0, snap.progressRatio(), 1e-6);
    }

    private static FileTransferTask awaitTask(
            BlockingQueue<FileTransferTask> queue,
            Predicate<FileTransferTask> condition
    ) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            FileTransferTask task = queue.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (task != null && condition.test(task)) {
                return task;
            }
        }
        assertNotNull(null, "Expected transfer state did not arrive in time");
        return null;
    }
}
