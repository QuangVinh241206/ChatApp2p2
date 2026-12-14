package com.p2p.chat.transfer;

import com.p2p.chat.network.protocol.JsonCodec;
import com.p2p.chat.storage.TransferCheckpointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/**
 * Dual-backed checkpoint store for Pause/Resume and Auto-Recovery:
 * <ul>
 *   <li>Always writes a local atomic JSON checkpoint under {@code <tempDir>/checkpoints/} so resume works offline.</li>
 *   <li>Delegates MongoDB mirroring to {@link TransferCheckpointRepository} when configured.</li>
 * </ul>
 */
public final class TransferCheckpointStore {

    private static final Logger log = LoggerFactory.getLogger(TransferCheckpointStore.class);

    private final Path checkpointDir;
    private final TransferCheckpointRepository remoteRepository;

    public TransferCheckpointStore(Path tempDir) {
        this(tempDir, null);
    }

    public TransferCheckpointStore(Path tempDir, TransferCheckpointRepository remoteRepository) {
        this.checkpointDir = tempDir.resolve("checkpoints");
        this.remoteRepository = remoteRepository;
    }

    public void save(TransferCheckpoint checkpoint) {
        saveLocal(checkpoint);
        if (remoteRepository != null) {
            remoteRepository.upsert(checkpoint);
        }
    }

    public Optional<TransferCheckpoint> load(String transferId) {
        Optional<TransferCheckpoint> local = loadLocal(transferId);
        if (local.isPresent()) {
            return local;
        }
        return remoteRepository != null ? remoteRepository.findByTransferId(transferId) : Optional.empty();
    }

    public void delete(String transferId) {
        deleteLocal(transferId);
        if (remoteRepository != null) {
            remoteRepository.deleteByTransferId(transferId);
        }
    }

    // ------------------------------------------------------------------ local file backend

    private void saveLocal(TransferCheckpoint checkpoint) {
        try {
            Files.createDirectories(checkpointDir);
            Path target = fileFor(checkpoint.transferId());
            Path tmp = checkpointDir.resolve(sanitize(checkpoint.transferId()) + ".json.tmp");
            Files.writeString(tmp, JsonCodec.toJson(checkpoint));
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.writeString(fileFor(checkpoint.transferId()), JsonCodec.toJson(checkpoint));
            } catch (IOException ex) {
                log.warn("Failed to persist local checkpoint {}: {}", checkpoint.transferId(), ex.getMessage());
            }
        }
    }

    private Optional<TransferCheckpoint> loadLocal(String transferId) {
        Path file = fileFor(transferId);
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonCodec.fromJson(Files.readString(file), TransferCheckpoint.class));
        } catch (IOException e) {
            log.warn("Corrupted local checkpoint {}: {}", transferId, e.getMessage());
            return Optional.empty();
        }
    }

    private void deleteLocal(String transferId) {
        try {
            Files.deleteIfExists(fileFor(transferId));
        } catch (IOException e) {
            log.debug("Could not delete local checkpoint {}: {}", transferId, e.getMessage());
        }
    }

    private Path fileFor(String transferId) {
        return checkpointDir.resolve(sanitize(transferId) + ".json");
    }

    private static String sanitize(String id) {
        return id.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
