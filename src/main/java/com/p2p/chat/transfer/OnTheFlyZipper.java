package com.p2p.chat.transfer;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Utility for On-the-Fly Directory Zipping before or while streaming P2P folder transfers.
 * TODO [Backend]: Extend with PipedInputStream/PipedOutputStream or streaming chunk callback if zero-staging is desired.
 */
public final class OnTheFlyZipper {

    private OnTheFlyZipper() {
    }

    /**
     * Compresses an entire directory tree into the target output stream (or staging archive)
     * using fast compression optimized for LAN speeds.
     */
    public static long zipDirectory(Path sourceDir, OutputStream destination) throws IOException {
        if (!Files.isDirectory(sourceDir)) {
            throw new IllegalArgumentException("Source path is not a directory: " + sourceDir);
        }

        long[] bytesRead = {0L};
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(destination))) {
            zos.setLevel(Deflater.BEST_SPEED);
            Path baseParent = sourceDir.getParent() != null ? sourceDir.getParent() : sourceDir;

            try (var paths = Files.walk(sourceDir)) {
                for (Path current : (Iterable<Path>) paths::iterator) {
                    String entryName = baseParent.relativize(current).toString().replace('\\', '/');
                    if (Files.isDirectory(current)) {
                        if (!entryName.endsWith("/")) {
                            entryName += "/";
                        }
                        zos.putNextEntry(new ZipEntry(entryName));
                        zos.closeEntry();
                    } else {
                        zos.putNextEntry(new ZipEntry(entryName));
                        try (InputStream in = Files.newInputStream(current)) {
                            bytesRead[0] += in.transferTo(zos);
                        }
                        zos.closeEntry();
                    }
                }
            }
        }
        return bytesRead[0];
    }
}
