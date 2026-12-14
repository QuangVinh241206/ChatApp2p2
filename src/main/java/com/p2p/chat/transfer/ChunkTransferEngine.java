package com.p2p.chat.transfer;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.ChunkState;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.model.SwarmChunkSnapshot;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolFrame;
import com.p2p.chat.network.protocol.TransferPayloads.FileAccept;
import com.p2p.chat.network.protocol.TransferPayloads.FileChunk;
import com.p2p.chat.network.protocol.TransferPayloads.FileChunkAck;
import com.p2p.chat.network.protocol.TransferPayloads.FileOffer;
import com.p2p.chat.network.protocol.TransferPayloads.FileReject;
import com.p2p.chat.network.protocol.TransferPayloads.TransferComplete;
import com.p2p.chat.network.protocol.TransferPayloads.TransferControl;
import com.p2p.chat.network.tcp.PeerConnection;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Core Phase 2 P2P File Transfer Engine.
 * <ul>
 *   <li>Random-access chunk I/O via NIO {@link FileChannel} with bounded concurrent streams on Java 22 Virtual Threads.</li>
 *   <li>End-to-end SHA-256 integrity verification before committing received files.</li>
 *   <li>On-the-fly directory zipping and optional safe auto-extraction at the receiver.</li>
 *   <li>Pause / Resume with persistent BitSet checkpoints (local file + MongoDB mirror) and automatic reconnect/recovery.</li>
 *   <li>Periodic 250 ms {@link AppEvent.SwarmSnapshotEvent} publishing for the Swarm Visualizer UI.</li>
 * </ul>
 */
public final class ChunkTransferEngine implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ChunkTransferEngine.class);

    public static final long SWARM_PUBLISH_INTERVAL_MS = 250L;
    private static final long OFFER_TIMEOUT_MS = 15_000L;
    private static final long ACK_TIMEOUT_MS = 10_000L;
    private static final long COMPLETE_TIMEOUT_MS = 30_000L;
    private static final int CHECKPOINT_FLUSH_STRIDE = 16;

    private final Options options;
    private final AppEventBus eventBus;
    private final PeerConnectionManager connectionManager;
    private final PeerDirectory peerDirectory;
    private final TransferCheckpointStore checkpointStore;

    private final Map<String, TransferSession> sessions = new ConcurrentHashMap<>();
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService swarmPublisher;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public record Options(
            int chunkSizeBytes,
            int maxConcurrentStreams,
            int autoRecoveryMaxRetries,
            int autoRecoveryBackoffMs,
            Path downloadDir,
            Path tempDir,
            boolean autoUnzipFolders
    ) {
        public static Options fromConfig(AppConfig config) {
            Objects.requireNonNull(config, "config");
            return new Options(
                    config.getChunkSizeBytes(),
                    config.getMaxConcurrentStreams(),
                    config.getAutoRecoveryMaxRetries(),
                    config.getAutoRecoveryBackoffMs(),
                    config.getDownloadDir(),
                    config.getTempDir(),
                    config.isAutoUnzipFolders()
            );
        }
    }

    public ChunkTransferEngine(
            AppConfig config,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            TransferCheckpointStore checkpointStore
    ) {
        this(Options.fromConfig(config), eventBus, connectionManager, peerDirectory, checkpointStore);
    }

    public ChunkTransferEngine(
            Options options,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            TransferCheckpointStore checkpointStore
    ) {
        this.options = Objects.requireNonNull(options, "options");
        this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager");
        this.peerDirectory = Objects.requireNonNull(peerDirectory, "peerDirectory");
        this.checkpointStore = Objects.requireNonNull(checkpointStore, "checkpointStore");

        registerProtocolHandlers();

        this.swarmPublisher = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("swarm-metrics-publisher").factory());
        this.swarmPublisher.scheduleAtFixedRate(
                this::publishSwarmSnapshots,
                SWARM_PUBLISH_INTERVAL_MS,
                SWARM_PUBLISH_INTERVAL_MS,
                TimeUnit.MILLISECONDS
        );
    }

    // ------------------------------------------------------------------ static NIO & integrity utilities

    public static int calculateTotalChunks(long totalBytes, int chunkSize) {
        if (totalBytes <= 0) {
            return 0;
        }
        return (int) ((totalBytes + chunkSize - 1L) / chunkSize);
    }

    public static byte[] readChunk(FileChannel channel, int chunkIndex, int chunkSize, long totalBytes) throws IOException {
        long offset = (long) chunkIndex * chunkSize;
        int length = (int) Math.min(chunkSize, totalBytes - offset);
        if (length <= 0) {
            return new byte[0];
        }
        byte[] data = new byte[length];
        ByteBuffer buffer = ByteBuffer.wrap(data);
        long position = offset;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, position);
            if (read == -1) {
                throw new IOException("Unexpected EOF reading chunk " + chunkIndex + " at offset " + position);
            }
            position += read;
        }
        return data;
    }

    public static void writeChunk(FileChannel channel, int chunkIndex, int chunkSize, byte[] data) throws IOException {
        long position = (long) chunkIndex * chunkSize;
        ByteBuffer buffer = ByteBuffer.wrap(data);
        while (buffer.hasRemaining()) {
            int written = channel.write(buffer, position);
            position += written;
        }
    }

    public static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65_536];
            try (InputStream is = Files.newInputStream(file)) {
                int read;
                while ((read = is.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            log.error("SHA-256 algorithm unavailable", e);
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    // ------------------------------------------------------------------ public API

    /**
     * Initiates a P2P transfer for a single file or directory (compressed on-the-fly) to {@code targetPeerId}.
     */
    public FileTransferTask startSend(String targetPeerId, boolean isGroup, Path sourcePath) {
        return startSendWithId(UUID.randomUUID().toString(), targetPeerId, isGroup, sourcePath);
    }

    /**
     * Initiates (or resumes with a known {@code transferId}) a P2P transfer for a file or directory.
     */
    public FileTransferTask startSendWithId(String transferId, String targetPeerId, boolean isGroup, Path sourcePath) {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(targetPeerId, "targetPeerId");
        Objects.requireNonNull(sourcePath, "sourcePath");

        boolean isDir = Files.isDirectory(sourcePath);
        String displayName = isDir ? sourcePath.getFileName() + ".zip" : sourcePath.getFileName().toString();
        String peerDisplayName = peerDirectory.find(targetPeerId)
                .map(PeerInfo::displayName)
                .orElse(targetPeerId);

        long initialSize = 0L;
        if (!isDir) {
            try {
                initialSize = Files.size(sourcePath);
            } catch (IOException ignored) {
            }
        }

        int initialChunks = Math.max(1, calculateTotalChunks(initialSize, options.chunkSizeBytes()));
        TransferSession session = new TransferSession(
                transferId,
                targetPeerId,
                peerDisplayName,
                isGroup,
                TransferDirection.SEND,
                sourcePath,
                displayName,
                isDir,
                initialSize,
                options.chunkSizeBytes(),
                initialChunks
        );
        sessions.put(transferId, session);
        publishTaskUpdate(session);

        virtualExecutor.submit(() -> runSenderSession(session));
        return session.toTaskSnapshot();
    }

    public void pause(String transferId) {
        TransferSession session = sessions.get(transferId);
        if (session == null || session.isTerminal()) {
            return;
        }
        session.setPaused(true);
        session.status = TransferStatus.PAUSED;
        session.tracker.resetInFlightToPending();
        persistCheckpointIfApplicable(session);
        publishTaskUpdate(session);

        sendControlQuietly(session.remotePeerId, PacketType.TRANSFER_PAUSE, transferId, "User paused transfer");
    }

    public void resume(String transferId) {
        TransferSession session = sessions.get(transferId);
        if (session == null) {
            return;
        }
        // Allow UI Resume button to retry a previously FAILED outbound send from its checkpoint
        if (session.status == TransferStatus.FAILED && session.direction == TransferDirection.SEND) {
            if (session.sourcePath != null && Files.exists(session.sourcePath)) {
                startSendWithId(session.transferId, session.remotePeerId, session.groupTransfer, session.sourcePath);
            }
            return;
        }
        if (session.isTerminal()) {
            return;
        }
        session.setPaused(false);
        session.status = TransferStatus.TRANSFERRING;
        publishTaskUpdate(session);

        sendControlQuietly(session.remotePeerId, PacketType.TRANSFER_RESUME, transferId, "User resumed transfer");
    }

    public void cancel(String transferId) {
        TransferSession session = sessions.get(transferId);
        if (session == null || session.isTerminal()) {
            return;
        }
        session.markCancelled("Cancelled by user");
        publishTaskUpdate(session);
        sendControlQuietly(session.remotePeerId, PacketType.TRANSFER_CANCEL, transferId, "Cancelled by user");
        cleanupSessionFiles(session, true);
    }

    public List<FileTransferTask> getActiveTransfers() {
        return sessions.values().stream()
                .map(TransferSession::toTaskSnapshot)
                .toList();
    }

    public Optional<SwarmChunkSnapshot> getSwarmSnapshot(String transferId) {
        TransferSession session = sessions.get(transferId);
        return session == null ? Optional.empty() : Optional.of(session.tracker.snapshot());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        swarmPublisher.shutdownNow();
        for (TransferSession session : sessions.values()) {
            if (!session.isTerminal()) {
                persistCheckpointIfApplicable(session);
                session.markCancelled("Engine shutting down");
            }
            session.closeChannelQuietly();
        }
        virtualExecutor.shutdownNow();
    }

    // ------------------------------------------------------------------ sender pipeline

    private void runSenderSession(TransferSession session) {
        Path transferFile = session.sourcePath;
        try {
            if (session.zippedFolder) {
                session.status = TransferStatus.ZIPPING;
                long rawDirSize = OnTheFlyZipper.computeDirectorySize(session.sourcePath);
                session.totalBytes = rawDirSize;
                publishTaskUpdate(session);

                Files.createDirectories(options.tempDir());
                Path tempZip = options.tempDir().resolve(session.transferId + "-" + sanitizeFileName(session.fileName));
                session.tempZipPath = tempZip;

                long zippedBytes = OnTheFlyZipper.zipDirectoryToFile(
                        session.sourcePath,
                        tempZip,
                        processed -> session.zipProcessedBytes = processed,
                        () -> session.cancelled
                );
                transferFile = tempZip;
                session.effectiveFilePath = tempZip;
                session.totalBytes = zippedBytes;
            } else {
                session.effectiveFilePath = transferFile;
                session.totalBytes = Files.size(transferFile);
            }

            if (session.cancelled) {
                return;
            }

            session.sha256 = computeSha256(transferFile);
            session.totalChunks = calculateTotalChunks(session.totalBytes, session.chunkSize);
            session.tracker = new SwarmMetricsTracker(
                    session.transferId,
                    Math.max(1, session.totalChunks),
                    session.totalBytes
            );
            publishTaskUpdate(session);

            int maxRetries = Math.max(0, options.autoRecoveryMaxRetries());
            int attempt = 0;

            while (!session.cancelled && !closed.get()) {
                try {
                    session.awaitIfPaused();
                    if (session.cancelled) {
                        return;
                    }

                    PeerConnection connection = resolvePeerConnection(session);
                    session.peerDisplayName = connection.remotePeer().displayName();

                    // 1. Send FILE_OFFER and wait for FILE_ACCEPT (including resume BitSet)
                    CompletableFuture<FileAccept> acceptFuture = new CompletableFuture<>();
                    session.offerAcceptFuture = acceptFuture;

                    FileOffer offer = new FileOffer(
                            session.transferId,
                            session.fileName,
                            session.totalBytes,
                            session.chunkSize,
                            session.totalChunks,
                            session.sha256,
                            session.zippedFolder,
                            session.groupTransfer,
                            session.groupTransfer ? session.remotePeerId : null
                    );
                    connection.send(ProtocolFrame.of(PacketType.FILE_OFFER, offer));

                    FileAccept accept = awaitFuture(acceptFuture, OFFER_TIMEOUT_MS, "FILE_ACCEPT");
                    BitSet receiverCompleted = TransferCheckpoint.decodeBitSet(accept.completedBitSetBase64());
                    synchronized (session.completedChunks) {
                        session.completedChunks.or(receiverCompleted);
                    }
                    long alreadyBytes = estimateCompletedBytes(session.completedChunks, session.chunkSize, session.totalBytes);
                    session.tracker.restoreCompletedChunks(session.completedChunks, alreadyBytes);

                    session.status = TransferStatus.TRANSFERRING;
                    session.errorMessage = null;
                    publishTaskUpdate(session);

                    // 2. Prepare completion future BEFORE sending the last chunk so we don't miss TRANSFER_COMPLETE
                    CompletableFuture<TransferComplete> completeFuture = new CompletableFuture<>();
                    session.completeFuture = completeFuture;

                    // 3. Stream missing chunks with bounded concurrency
                    if (session.totalChunks > 0) {
                        sendRemainingChunks(session, connection, transferFile);
                    }

                    if (session.cancelled) {
                        return;
                    }

                    // 4. Wait for receiver's SHA-256 verification confirmation
                    TransferComplete complete = awaitFuture(completeFuture, COMPLETE_TIMEOUT_MS, "TRANSFER_COMPLETE");
                    if (!complete.verified()) {
                        throw new IOException("Receiver verification failed: " + complete.errorMessage());
                    }

                    session.status = TransferStatus.COMPLETED;
                    session.updatedAt = Instant.now();
                    checkpointStore.delete(session.transferId);
                    cleanupTempZip(session);
                    publishTaskUpdate(session);
                    eventBus.publish(new AppEvent.SwarmSnapshotEvent(session.tracker.snapshot()));
                    log.info("Completed P2P file send {} ({} bytes) to {}",
                            session.fileName, session.totalBytes, session.peerDisplayName);
                    return;

                } catch (CancellationException e) {
                    return;
                } catch (TransferRejectedException e) {
                    session.status = TransferStatus.FAILED;
                    session.errorMessage = e.getMessage();
                    publishTaskUpdate(session);
                    cleanupTempZip(session);
                    return;
                } catch (Exception e) {
                    if (session.cancelled || closed.get()) {
                        return;
                    }
                    attempt++;
                    session.retryCount = attempt;
                    session.failPendingAcks(e);
                    session.tracker.resetInFlightToPending();
                    persistCheckpointIfApplicable(session);

                    if (attempt > maxRetries) {
                        session.status = TransferStatus.FAILED;
                        session.errorMessage = "Transfer failed after " + maxRetries + " retries: " + e.getMessage();
                        publishTaskUpdate(session);
                        cleanupTempZip(session);
                        log.warn("Transfer {} failed permanently: {}", session.transferId, session.errorMessage);
                        return;
                    }

                    session.status = TransferStatus.RECOVERING;
                    session.errorMessage = "Recovering (attempt " + attempt + "/" + maxRetries + "): " + e.getMessage();
                    publishTaskUpdate(session);
                    log.info("Auto-recovering transfer {} (attempt {}/{}): {}",
                            session.transferId, attempt, maxRetries, e.getMessage());

                    long backoffMs = Math.max(100L, (long) options.autoRecoveryBackoffMs() * attempt);
                    session.sleepInterruptibly(backoffMs);
                }
            }
        } catch (CancellationException e) {
            // already marked cancelled
        } catch (Exception e) {
            if (!session.cancelled) {
                session.status = TransferStatus.FAILED;
                session.errorMessage = e.getMessage();
                publishTaskUpdate(session);
                cleanupTempZip(session);
                log.error("Unexpected error in sender session {}", session.transferId, e);
            }
        }
    }

    private void sendRemainingChunks(TransferSession session, PeerConnection connection, Path file) throws Exception {
        int maxStreams = Math.max(1, options.maxConcurrentStreams());
        Semaphore permits = new Semaphore(maxStreams);
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        AtomicInteger inFlight = new AtomicInteger(0);
        CompletableFuture<Void> allDone = new CompletableFuture<>();

        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            for (int chunkIndex = 0; chunkIndex < session.totalChunks; chunkIndex++) {
                session.awaitIfPaused();
                if (session.cancelled) {
                    throw new CancellationException("Transfer cancelled");
                }
                if (firstError.get() != null) {
                    break;
                }
                synchronized (session.completedChunks) {
                    if (session.completedChunks.get(chunkIndex)) {
                        continue;
                    }
                }

                permits.acquire();
                if (session.cancelled) {
                    permits.release();
                    throw new CancellationException("Transfer cancelled");
                }
                if (firstError.get() != null) {
                    permits.release();
                    break;
                }

                final int idx = chunkIndex;
                inFlight.incrementAndGet();
                virtualExecutor.submit(() -> {
                    try {
                        sendSingleChunk(session, connection, channel, idx);
                    } catch (Throwable t) {
                        firstError.compareAndSet(null, t);
                    } finally {
                        permits.release();
                        if (inFlight.decrementAndGet() == 0 && firstError.get() != null) {
                            allDone.complete(null);
                        }
                    }
                });
            }

            // Wait for all currently dispatched chunk workers to drain
            while (inFlight.get() > 0) {
                Thread.sleep(10);
            }
        }

        Throwable failure = firstError.get();
        if (failure != null) {
            if (failure instanceof Exception ex) {
                throw ex;
            }
            throw new IOException("Chunk worker error", failure);
        }
    }

    private void sendSingleChunk(
            TransferSession session,
            PeerConnection connection,
            FileChannel channel,
            int chunkIndex
    ) throws Exception {
        session.awaitIfPaused();
        if (session.cancelled) {
            throw new CancellationException("Transfer cancelled");
        }

        session.tracker.markChunk(chunkIndex, ChunkState.ACTIVE);
        byte[] data = readChunk(channel, chunkIndex, session.chunkSize, session.totalBytes);
        long offset = (long) chunkIndex * session.chunkSize;

        CompletableFuture<FileChunkAck> ackFuture = new CompletableFuture<>();
        session.pendingAcks.put(chunkIndex, ackFuture);

        try {
            FileChunk header = new FileChunk(session.transferId, chunkIndex, offset, data.length);
            connection.send(ProtocolFrame.of(PacketType.FILE_CHUNK, header, data));

            FileChunkAck ack = awaitFuture(ackFuture, ACK_TIMEOUT_MS, "FILE_CHUNK_ACK #" + chunkIndex);
            if (!ack.ok()) {
                session.tracker.markChunk(chunkIndex, ChunkState.FAILED);
                throw new IOException("Peer rejected chunk #" + chunkIndex + ": " + ack.errorMessage());
            }

            synchronized (session.completedChunks) {
                session.completedChunks.set(chunkIndex);
            }
            session.tracker.recordChunkCompleted(chunkIndex, session.remotePeerId, data.length);
            if (session.completedChunksCount() % CHECKPOINT_FLUSH_STRIDE == 0) {
                persistCheckpointIfApplicable(session);
            }
        } catch (Exception e) {
            session.tracker.markChunk(chunkIndex, ChunkState.FAILED);
            throw e;
        } finally {
            session.pendingAcks.remove(chunkIndex);
        }
    }

    private PeerConnection resolvePeerConnection(TransferSession session) throws IOException {
        Optional<PeerConnection> existing = connectionManager.getConnection(session.remotePeerId);
        if (existing.isPresent()) {
            return existing.get();
        }
        Optional<PeerInfo> knownPeer = peerDirectory.find(session.remotePeerId);
        if (knownPeer.isPresent()) {
            return connectionManager.getOrConnect(knownPeer.get());
        }
        throw new IOException("Peer " + session.remotePeerId + " is not connected or discovered");
    }

    // ------------------------------------------------------------------ receiver protocol handlers

    private void registerProtocolHandlers() {
        connectionManager.registerHandler(PacketType.FILE_OFFER, this::onFileOffer);
        connectionManager.registerHandler(PacketType.FILE_ACCEPT, this::onFileAccept);
        connectionManager.registerHandler(PacketType.FILE_REJECT, this::onFileReject);
        connectionManager.registerHandler(PacketType.FILE_CHUNK, this::onFileChunk);
        connectionManager.registerHandler(PacketType.FILE_CHUNK_ACK, this::onFileChunkAck);
        connectionManager.registerHandler(PacketType.TRANSFER_PAUSE, this::onTransferPause);
        connectionManager.registerHandler(PacketType.TRANSFER_RESUME, this::onTransferResume);
        connectionManager.registerHandler(PacketType.TRANSFER_CANCEL, this::onTransferCancel);
        connectionManager.registerHandler(PacketType.TRANSFER_COMPLETE, this::onTransferComplete);
    }

    private void onFileOffer(PeerConnection from, ProtocolFrame frame) throws Exception {
        FileOffer offer = frame.header(FileOffer.class);
        if (offer == null || offer.transferId() == null || offer.fileName() == null) {
            return;
        }

        String safeName = sanitizeFileName(offer.fileName());
        Files.createDirectories(options.tempDir());
        Files.createDirectories(options.downloadDir());

        TransferSession session = sessions.get(offer.transferId());
        if (session == null || session.isTerminal()) {
            Path partPath = options.tempDir().resolve(offer.transferId() + ".part");
            BitSet restoredBits = new BitSet();

            Optional<TransferCheckpoint> saved = checkpointStore.load(offer.transferId());
            if (saved.isPresent()) {
                TransferCheckpoint cp = saved.get();
                Path savedPart = Path.of(cp.tempFilePath());
                if (Files.exists(savedPart)
                        && cp.totalBytes() == offer.totalBytes()
                        && cp.chunkSize() == offer.chunkSize()
                        && Objects.equals(cp.sha256(), offer.sha256())) {
                    partPath = savedPart;
                    restoredBits = cp.toBitSet();
                    log.info("Resuming receive {} with {}/{} chunks already on disk",
                            offer.transferId(), restoredBits.cardinality(), offer.totalChunks());
                }
            }

            session = new TransferSession(
                    offer.transferId(),
                    from.peerId(),
                    from.remotePeer().displayName(),
                    offer.groupTransfer(),
                    TransferDirection.RECEIVE,
                    partPath,
                    safeName,
                    offer.zippedFolder(),
                    offer.totalBytes(),
                    offer.chunkSize(),
                    offer.totalChunks()
            );
            session.sha256 = offer.sha256();
            session.effectiveFilePath = partPath;
            synchronized (session.completedChunks) {
                session.completedChunks.or(restoredBits);
            }
            long restoredBytes = estimateCompletedBytes(restoredBits, offer.chunkSize(), offer.totalBytes());
            session.tracker.restoreCompletedChunks(restoredBits, restoredBytes);
            session.receiveChannel = FileChannel.open(
                    partPath,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.READ,
                    StandardOpenOption.WRITE
            );
            session.status = TransferStatus.TRANSFERRING;
            sessions.put(offer.transferId(), session);
        } else {
            // Sender reconnected during auto-recovery for an already-open receive session
            session.setPaused(false);
            session.status = TransferStatus.TRANSFERRING;
        }

        String bitSetBase64;
        synchronized (session.completedChunks) {
            bitSetBase64 = TransferCheckpoint.encodeBitSet(session.completedChunks);
        }
        publishTaskUpdate(session);
        from.send(ProtocolFrame.of(PacketType.FILE_ACCEPT, new FileAccept(offer.transferId(), bitSetBase64)));

        // Handle 0-byte empty file immediately
        if (offer.totalChunks() == 0) {
            TransferSession finalSession = session;
            virtualExecutor.submit(() -> finalizeReceive(from, finalSession));
        }
    }

    private void onFileAccept(PeerConnection from, ProtocolFrame frame) throws Exception {
        FileAccept accept = frame.header(FileAccept.class);
        TransferSession session = sessions.get(accept.transferId());
        if (session != null && session.offerAcceptFuture != null) {
            session.offerAcceptFuture.complete(accept);
        }
    }

    private void onFileReject(PeerConnection from, ProtocolFrame frame) throws Exception {
        FileReject reject = frame.header(FileReject.class);
        TransferSession session = sessions.get(reject.transferId());
        if (session != null && session.offerAcceptFuture != null) {
            session.offerAcceptFuture.completeExceptionally(
                    new TransferRejectedException("Peer rejected file offer: " + reject.reason()));
        }
    }

    private void onFileChunk(PeerConnection from, ProtocolFrame frame) throws Exception {
        FileChunk header = frame.header(FileChunk.class);
        TransferSession session = sessions.get(header.transferId());
        if (session == null || session.cancelled || session.receiveChannel == null) {
            from.send(ProtocolFrame.of(PacketType.FILE_CHUNK_ACK,
                    new FileChunkAck(header.transferId(), header.chunkIndex(), false, "No active receive session")));
            return;
        }

        byte[] payload = frame.binaryPayload();
        try {
            session.tracker.markChunk(header.chunkIndex(), ChunkState.ACTIVE);
            writeChunk(session.receiveChannel, header.chunkIndex(), session.chunkSize, payload);

            int completedCount;
            synchronized (session.completedChunks) {
                session.completedChunks.set(header.chunkIndex());
                completedCount = session.completedChunks.cardinality();
            }
            session.tracker.recordChunkCompleted(header.chunkIndex(), from.peerId(), payload.length);

            if (completedCount % CHECKPOINT_FLUSH_STRIDE == 0) {
                persistCheckpointIfApplicable(session);
            }

            from.send(ProtocolFrame.of(PacketType.FILE_CHUNK_ACK,
                    new FileChunkAck(header.transferId(), header.chunkIndex(), true, null)));

            if (completedCount >= session.totalChunks && session.finalizing.compareAndSet(false, true)) {
                TransferSession finalSession = session;
                virtualExecutor.submit(() -> finalizeReceive(from, finalSession));
            }
        } catch (IOException e) {
            session.tracker.markChunk(header.chunkIndex(), ChunkState.FAILED);
            from.send(ProtocolFrame.of(PacketType.FILE_CHUNK_ACK,
                    new FileChunkAck(header.transferId(), header.chunkIndex(), false, e.getMessage())));
        }
    }

    private void finalizeReceive(PeerConnection from, TransferSession session) {
        try {
            if (session.receiveChannel != null) {
                session.receiveChannel.force(true);
                session.closeChannelQuietly();
            }

            Path partFile = session.effectiveFilePath;
            String actualSha256 = computeSha256(partFile);
            if (session.sha256 != null && !session.sha256.isBlank()
                    && !session.sha256.equalsIgnoreCase(actualSha256)) {
                session.status = TransferStatus.FAILED;
                session.errorMessage = "SHA-256 verification failed";
                publishTaskUpdate(session);
                from.send(ProtocolFrame.of(PacketType.TRANSFER_COMPLETE,
                        new TransferComplete(session.transferId, false, actualSha256, session.errorMessage)));
                return;
            }

            Path destination = resolveUniqueDownloadPath(options.downloadDir(), session.fileName);
            Files.move(partFile, destination, StandardCopyOption.REPLACE_EXISTING);

            Path finalOutputPath = destination;
            if (session.zippedFolder && options.autoUnzipFolders()) {
                String folderBase = session.fileName.endsWith(".zip")
                        ? session.fileName.substring(0, session.fileName.length() - 4)
                        : session.fileName;
                Path extractTarget = resolveUniqueDownloadPath(options.downloadDir(), folderBase);
                OnTheFlyZipper.unzipArchive(destination, extractTarget);
                finalOutputPath = extractTarget;
            }

            session.effectiveFilePath = finalOutputPath;
            session.status = TransferStatus.COMPLETED;
            session.updatedAt = Instant.now();
            checkpointStore.delete(session.transferId);
            publishTaskUpdate(session);
            eventBus.publish(new AppEvent.SwarmSnapshotEvent(session.tracker.snapshot()));

            from.send(ProtocolFrame.of(PacketType.TRANSFER_COMPLETE,
                    new TransferComplete(session.transferId, true, actualSha256, null)));
            log.info("Received and verified {} -> {} ({} bytes)",
                    session.fileName, finalOutputPath, session.totalBytes);
        } catch (Exception e) {
            session.status = TransferStatus.FAILED;
            session.errorMessage = "Finalize failed: " + e.getMessage();
            publishTaskUpdate(session);
            try {
                from.send(ProtocolFrame.of(PacketType.TRANSFER_COMPLETE,
                        new TransferComplete(session.transferId, false, null, session.errorMessage)));
            } catch (IOException ignored) {
            }
            log.error("Failed finalizing receive {}", session.transferId, e);
        }
    }

    private void onFileChunkAck(PeerConnection from, ProtocolFrame frame) throws Exception {
        FileChunkAck ack = frame.header(FileChunkAck.class);
        TransferSession session = sessions.get(ack.transferId());
        if (session == null) {
            return;
        }
        CompletableFuture<FileChunkAck> pending = session.pendingAcks.get(ack.chunkIndex());
        if (pending != null) {
            pending.complete(ack);
        }
    }

    private void onTransferPause(PeerConnection from, ProtocolFrame frame) throws Exception {
        TransferControl ctrl = frame.header(TransferControl.class);
        TransferSession session = sessions.get(ctrl.transferId());
        if (session != null && !session.isTerminal()) {
            session.setPaused(true);
            session.status = TransferStatus.PAUSED;
            session.tracker.resetInFlightToPending();
            persistCheckpointIfApplicable(session);
            publishTaskUpdate(session);
        }
    }

    private void onTransferResume(PeerConnection from, ProtocolFrame frame) throws Exception {
        TransferControl ctrl = frame.header(TransferControl.class);
        TransferSession session = sessions.get(ctrl.transferId());
        if (session != null && !session.isTerminal()) {
            session.setPaused(false);
            session.status = TransferStatus.TRANSFERRING;
            publishTaskUpdate(session);
        }
    }

    private void onTransferCancel(PeerConnection from, ProtocolFrame frame) throws Exception {
        TransferControl ctrl = frame.header(TransferControl.class);
        TransferSession session = sessions.get(ctrl.transferId());
        if (session != null && !session.isTerminal()) {
            session.markCancelled("Cancelled by peer: " + ctrl.reason());
            publishTaskUpdate(session);
            cleanupSessionFiles(session, true);
        }
    }

    private void onTransferComplete(PeerConnection from, ProtocolFrame frame) throws Exception {
        TransferComplete complete = frame.header(TransferComplete.class);
        TransferSession session = sessions.get(complete.transferId());
        if (session != null && session.completeFuture != null) {
            session.completeFuture.complete(complete);
        }
    }

    // ------------------------------------------------------------------ helpers & periodic swarm publisher

    private void publishSwarmSnapshots() {
        for (TransferSession session : sessions.values()) {
            TransferStatus st = session.status;
            if (st == TransferStatus.TRANSFERRING || st == TransferStatus.ZIPPING || st == TransferStatus.RECOVERING) {
                SwarmChunkSnapshot snapshot = session.tracker.snapshot();
                eventBus.publish(new AppEvent.SwarmSnapshotEvent(snapshot));
                eventBus.publish(new AppEvent.TransferUpdatedEvent(session.toTaskSnapshot(snapshot)));
            }
        }
    }

    private void publishTaskUpdate(TransferSession session) {
        session.updatedAt = Instant.now();
        eventBus.publish(new AppEvent.TransferUpdatedEvent(session.toTaskSnapshot()));
    }

    private void persistCheckpointIfApplicable(TransferSession session) {
        if (session.effectiveFilePath == null || session.sha256 == null) {
            return;
        }
        String encoded;
        synchronized (session.completedChunks) {
            encoded = TransferCheckpoint.encodeBitSet(session.completedChunks);
        }
        checkpointStore.save(new TransferCheckpoint(
                session.transferId,
                session.fileName,
                session.totalBytes,
                session.chunkSize,
                session.totalChunks,
                session.sha256,
                session.zippedFolder,
                session.effectiveFilePath.toAbsolutePath().toString(),
                encoded,
                Instant.now()
        ));
    }

    private void cleanupSessionFiles(TransferSession session, boolean deleteCheckpoint) {
        session.closeChannelQuietly();
        if (deleteCheckpoint) {
            checkpointStore.delete(session.transferId);
        }
        if (session.direction == TransferDirection.RECEIVE
                && session.effectiveFilePath != null
                && session.effectiveFilePath.toString().endsWith(".part")) {
            try {
                Files.deleteIfExists(session.effectiveFilePath);
            } catch (IOException ignored) {
            }
        }
        cleanupTempZip(session);
    }

    private void cleanupTempZip(TransferSession session) {
        if (session.tempZipPath != null) {
            try {
                Files.deleteIfExists(session.tempZipPath);
            } catch (IOException ignored) {
            }
        }
    }

    private void sendControlQuietly(String peerId, PacketType type, String transferId, String reason) {
        try {
            connectionManager.send(peerId, ProtocolFrame.of(type, new TransferControl(transferId, reason)));
        } catch (IOException e) {
            log.debug("Could not send {} for {} to {}: {}", type, transferId, peerId, e.getMessage());
        }
    }

    private static <T> T awaitFuture(CompletableFuture<T> future, long timeoutMs, String label) throws Exception {
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Timed out waiting for " + label + " after " + timeoutMs + " ms", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw new IOException(label + " failed", cause);
        }
    }

    private static long estimateCompletedBytes(BitSet completed, int chunkSize, long totalBytes) {
        if (completed == null || completed.isEmpty() || totalBytes <= 0) {
            return 0L;
        }
        long bytes = 0L;
        for (int i = completed.nextSetBit(0); i >= 0; i = completed.nextSetBit(i + 1)) {
            long offset = (long) i * chunkSize;
            if (offset < totalBytes) {
                bytes += Math.min(chunkSize, totalBytes - offset);
            }
        }
        return bytes;
    }

    private static String sanitizeFileName(String rawName) {
        String name = Path.of(rawName.replace('\\', '/')).getFileName().toString();
        return name.isBlank() ? "received-file" : name;
    }

    private static Path resolveUniqueDownloadPath(Path dir, String fileName) {
        Path candidate = dir.resolve(fileName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int counter = 1;
        while (Files.exists(candidate)) {
            candidate = dir.resolve(base + " (" + counter + ")" + ext);
            counter++;
        }
        return candidate;
    }

    private static final class TransferRejectedException extends IOException {
        TransferRejectedException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ per-transfer mutable state

    private static final class TransferSession {
        final String transferId;
        final String remotePeerId;
        volatile String peerDisplayName;
        final boolean groupTransfer;
        final TransferDirection direction;
        final Path sourcePath;
        final String fileName;
        final boolean zippedFolder;
        final int chunkSize;
        final Instant createdAt = Instant.now();

        volatile Path effectiveFilePath;
        volatile Path tempZipPath;
        volatile long totalBytes;
        volatile long zipProcessedBytes;
        volatile int totalChunks;
        volatile String sha256;
        volatile TransferStatus status = TransferStatus.QUEUED;
        volatile int retryCount = 0;
        volatile String errorMessage;
        volatile Instant updatedAt = createdAt;

        volatile SwarmMetricsTracker tracker;
        final BitSet completedChunks = new BitSet();
        final Map<Integer, CompletableFuture<FileChunkAck>> pendingAcks = new ConcurrentHashMap<>();
        volatile CompletableFuture<FileAccept> offerAcceptFuture;
        volatile CompletableFuture<TransferComplete> completeFuture;
        volatile FileChannel receiveChannel;
        final AtomicBoolean finalizing = new AtomicBoolean(false);

        private final ReentrantLock stateLock = new ReentrantLock();
        private final Condition stateChanged = stateLock.newCondition();
        volatile boolean paused = false;
        volatile boolean cancelled = false;

        TransferSession(
                String transferId,
                String remotePeerId,
                String peerDisplayName,
                boolean groupTransfer,
                TransferDirection direction,
                Path sourcePath,
                String fileName,
                boolean zippedFolder,
                long totalBytes,
                int chunkSize,
                int totalChunks
        ) {
            this.transferId = transferId;
            this.remotePeerId = remotePeerId;
            this.peerDisplayName = peerDisplayName;
            this.groupTransfer = groupTransfer;
            this.direction = direction;
            this.sourcePath = sourcePath;
            this.fileName = fileName;
            this.zippedFolder = zippedFolder;
            this.totalBytes = totalBytes;
            this.chunkSize = chunkSize;
            this.totalChunks = totalChunks;
            this.tracker = new SwarmMetricsTracker(transferId, Math.max(1, totalChunks), totalBytes);
        }

        boolean isTerminal() {
            return status == TransferStatus.COMPLETED
                    || status == TransferStatus.FAILED
                    || status == TransferStatus.CANCELLED;
        }

        void setPaused(boolean value) {
            stateLock.lock();
            try {
                this.paused = value;
                stateChanged.signalAll();
            } finally {
                stateLock.unlock();
            }
        }

        void markCancelled(String reason) {
            stateLock.lock();
            try {
                this.cancelled = true;
                this.paused = false;
                this.status = TransferStatus.CANCELLED;
                this.errorMessage = reason;
                stateChanged.signalAll();
            } finally {
                stateLock.unlock();
            }
            CancellationException ex = new CancellationException(reason);
            if (offerAcceptFuture != null) {
                offerAcceptFuture.completeExceptionally(ex);
            }
            if (completeFuture != null) {
                completeFuture.completeExceptionally(ex);
            }
            failPendingAcks(ex);
        }

        void awaitIfPaused() throws InterruptedException {
            stateLock.lock();
            try {
                while (paused && !cancelled) {
                    stateChanged.await();
                }
            } finally {
                stateLock.unlock();
            }
        }

        void sleepInterruptibly(long millis) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            stateLock.lock();
            try {
                while (!cancelled) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        return;
                    }
                    stateChanged.awaitNanos(remaining);
                }
            } finally {
                stateLock.unlock();
            }
        }

        void failPendingAcks(Throwable error) {
            for (CompletableFuture<FileChunkAck> f : pendingAcks.values()) {
                f.completeExceptionally(error);
            }
            pendingAcks.clear();
        }

        int completedChunksCount() {
            synchronized (completedChunks) {
                return completedChunks.cardinality();
            }
        }

        void closeChannelQuietly() {
            FileChannel ch = receiveChannel;
            receiveChannel = null;
            if (ch != null) {
                try {
                    ch.close();
                } catch (IOException ignored) {
                }
            }
        }

        FileTransferTask toTaskSnapshot() {
            return toTaskSnapshot(tracker.snapshot());
        }

        FileTransferTask toTaskSnapshot(SwarmChunkSnapshot snap) {
            long transferred = status == TransferStatus.ZIPPING
                    ? zipProcessedBytes
                    : (status == TransferStatus.COMPLETED ? totalBytes : tracker.getTransferredBytes());
            String pathStr = effectiveFilePath != null
                    ? effectiveFilePath.toAbsolutePath().toString()
                    : (sourcePath != null ? sourcePath.toAbsolutePath().toString() : "");
            return new FileTransferTask(
                    transferId,
                    remotePeerId,
                    groupTransfer,
                    peerDisplayName,
                    direction,
                    pathStr,
                    fileName,
                    zippedFolder,
                    totalBytes,
                    transferred,
                    sha256,
                    status,
                    snap.totalSpeedBytesPerSec(),
                    snap.etaSeconds(),
                    retryCount,
                    errorMessage,
                    createdAt,
                    updatedAt
            );
        }
    }
}
