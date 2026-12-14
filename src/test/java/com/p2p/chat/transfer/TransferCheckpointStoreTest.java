package com.p2p.chat.transfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferCheckpointStoreTest {

    @Test
    void bitSetEncodingAndIndexListRoundTrip() {
        BitSet bits = new BitSet();
        bits.set(0);
        bits.set(3);
        bits.set(15);
        bits.set(64);

        String encoded = TransferCheckpoint.encodeBitSet(bits);
        BitSet decoded = TransferCheckpoint.decodeBitSet(encoded);
        assertEquals(bits, decoded);

        List<Integer> indices = TransferCheckpoint.toIndexList(bits);
        assertEquals(List.of(0, 3, 15, 64), indices);
        assertEquals(bits, TransferCheckpoint.fromIndexList(indices));
    }

    @Test
    void localCheckpointStoreSavesLoadsAndDeletes(@TempDir Path tempDir) {
        TransferCheckpointStore store = new TransferCheckpointStore(tempDir, null);

        BitSet completed = new BitSet();
        completed.set(0, 5);
        TransferCheckpoint cp = new TransferCheckpoint(
                "tx-123",
                "video.mp4",
                1024 * 1024L,
                65536,
                16,
                "abc123sha",
                false,
                tempDir.resolve("tx-123.part").toString(),
                TransferCheckpoint.encodeBitSet(completed),
                Instant.now()
        );

        store.save(cp);
        Optional<TransferCheckpoint> loaded = store.load("tx-123");

        assertTrue(loaded.isPresent());
        assertEquals("video.mp4", loaded.get().fileName());
        assertEquals(5, loaded.get().toBitSet().cardinality());

        store.delete("tx-123");
        assertTrue(store.load("tx-123").isEmpty());
    }
}
