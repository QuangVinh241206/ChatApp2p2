package com.p2p.chat.transfer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Core chunked transfer, SHA-256 verification, Pause/Resume & Auto-Recovery engine.
 * TODO [Backend]: Implement RandomAccessFile chunk read/write, BitSet checkpoint persistence,
 * and automatic reconnection loop on SocketException.
 */
public final class ChunkTransferEngine {

    private static final Logger log = LoggerFactory.getLogger(ChunkTransferEngine.class);

    public static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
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
}
