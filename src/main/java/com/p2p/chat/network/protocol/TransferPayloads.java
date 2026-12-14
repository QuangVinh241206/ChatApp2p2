package com.p2p.chat.network.protocol;

/**
 * JSON header payloads for Phase 2 chunked P2P file transfer frames.
 */
public final class TransferPayloads {

    private TransferPayloads() {
    }

    /**
     * Header for {@link PacketType#FILE_OFFER}.
     */
    public record FileOffer(
            String transferId,
            String fileName,
            long totalBytes,
            int chunkSize,
            int totalChunks,
            String sha256,
            boolean zippedFolder,
            boolean groupTransfer,
            String groupId
    ) {
    }

    /**
     * Header for {@link PacketType#FILE_ACCEPT}.
     * {@code completedBitSetBase64} carries a Base64-encoded {@link java.util.BitSet} of chunks
     * already present at the receiver so interrupted transfers resume without resending completed chunks.
     */
    public record FileAccept(
            String transferId,
            String completedBitSetBase64
    ) {
    }

    /**
     * Header for {@link PacketType#FILE_REJECT}.
     */
    public record FileReject(
            String transferId,
            String reason
    ) {
    }

    /**
     * Header for {@link PacketType#FILE_CHUNK}. Raw chunk bytes are stored in the frame's binary payload.
     */
    public record FileChunk(
            String transferId,
            int chunkIndex,
            long offset,
            int length
    ) {
    }

    /**
     * Header for {@link PacketType#FILE_CHUNK_ACK}.
     */
    public record FileChunkAck(
            String transferId,
            int chunkIndex,
            boolean ok,
            String errorMessage
    ) {
    }

    /**
     * Header for {@link PacketType#TRANSFER_PAUSE}, {@link PacketType#TRANSFER_RESUME},
     * and {@link PacketType#TRANSFER_CANCEL}.
     */
    public record TransferControl(
            String transferId,
            String reason
    ) {
    }

    /**
     * Header for {@link PacketType#TRANSFER_COMPLETE}.
     */
    public record TransferComplete(
            String transferId,
            boolean verified,
            String sha256,
            String errorMessage
    ) {
    }
}
