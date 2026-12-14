package com.p2p.chat.transfer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.List;

/**
 * Persistent resume checkpoint for an in-progress P2P file transfer.
 */
public record TransferCheckpoint(
        String transferId,
        String fileName,
        long totalBytes,
        int chunkSize,
        int totalChunks,
        String sha256,
        boolean zippedFolder,
        String tempFilePath,
        String completedChunksBase64,
        Instant updatedAt
) {
    public BitSet toBitSet() {
        return decodeBitSet(completedChunksBase64);
    }

    public static String encodeBitSet(BitSet bitSet) {
        if (bitSet == null || bitSet.isEmpty()) {
            return "";
        }
        return Base64.getEncoder().encodeToString(bitSet.toByteArray());
    }

    public static BitSet decodeBitSet(String base64) {
        if (base64 == null || base64.isBlank()) {
            return new BitSet();
        }
        return BitSet.valueOf(Base64.getDecoder().decode(base64));
    }

    public static List<Integer> toIndexList(BitSet bitSet) {
        List<Integer> indices = new ArrayList<>();
        if (bitSet != null) {
            for (int i = bitSet.nextSetBit(0); i >= 0; i = bitSet.nextSetBit(i + 1)) {
                indices.add(i);
            }
        }
        return indices;
    }

    public static BitSet fromIndexList(List<Integer> indices) {
        BitSet bitSet = new BitSet();
        if (indices != null) {
            for (Integer idx : indices) {
                if (idx != null && idx >= 0) {
                    bitSet.set(idx);
                }
            }
        }
        return bitSet;
    }
}
