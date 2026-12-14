package com.p2p.chat.transfer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Streaming directory archiver & safe extractor for On-the-Fly Folder Transfers.
 * <p>
 * Uses 64 KB buffered streaming with {@link Deflater#BEST_SPEED} optimized for LAN throughput,
 * supports live progress callbacks and cancellation, and defends against Zip-Slip path traversal on extract.
 */
public final class OnTheFlyZipper {

    private static final int IO_BUFFER_BYTES = 64 * 1024;

    private OnTheFlyZipper() {
    }

    /**
     * Compresses an entire directory tree into the target output stream.
     */
    public static long zipDirectory(Path sourceDir, OutputStream destination) throws IOException {
        return zipDirectory(sourceDir, destination, null, () -> false);
    }

    /**
     * Compresses an entire directory tree into {@code destination} with streaming progress reporting
     * and cooperative cancellation.
     *
     * @return total uncompressed source bytes processed
     */
    public static long zipDirectory(
            Path sourceDir,
            OutputStream destination,
            LongConsumer progressBytesCallback,
            BooleanSupplier cancelled
    ) throws IOException {
        if (!Files.isDirectory(sourceDir)) {
            throw new IllegalArgumentException("Source path is not a directory: " + sourceDir);
        }

        long totalRead = 0L;
        byte[] buffer = new byte[IO_BUFFER_BYTES];
        Path baseParent = sourceDir.getParent() != null ? sourceDir.getParent() : sourceDir;

        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(destination, IO_BUFFER_BYTES))) {
            zos.setLevel(Deflater.BEST_SPEED);

            try (var paths = Files.walk(sourceDir)) {
                for (Path current : (Iterable<Path>) paths::iterator) {
                    if (cancelled != null && cancelled.getAsBoolean()) {
                        throw new CancellationException("Directory zipping cancelled");
                    }
                    String entryName = baseParent.relativize(current).toString().replace('\\', '/');
                    if (Files.isDirectory(current)) {
                        if (!entryName.endsWith("/")) {
                            entryName += "/";
                        }
                        zos.putNextEntry(new ZipEntry(entryName));
                        zos.closeEntry();
                    } else {
                        zos.putNextEntry(new ZipEntry(entryName));
                        try (InputStream in = new BufferedInputStream(Files.newInputStream(current), IO_BUFFER_BYTES)) {
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                if (cancelled != null && cancelled.getAsBoolean()) {
                                    throw new CancellationException("Directory zipping cancelled");
                                }
                                zos.write(buffer, 0, read);
                                totalRead += read;
                                if (progressBytesCallback != null) {
                                    progressBytesCallback.accept(totalRead);
                                }
                            }
                        }
                        zos.closeEntry();
                    }
                }
            }
        }
        return totalRead;
    }

    /**
     * Compresses {@code sourceDir} to a temporary archive file, cleaning up the partial file on error or cancellation.
     *
     * @return compressed archive size in bytes
     */
    public static long zipDirectoryToFile(
            Path sourceDir,
            Path targetZipFile,
            LongConsumer progressBytesCallback,
            BooleanSupplier cancelled
    ) throws IOException {
        if (targetZipFile.getParent() != null) {
            Files.createDirectories(targetZipFile.getParent());
        }
        try (OutputStream out = Files.newOutputStream(targetZipFile)) {
            zipDirectory(sourceDir, out, progressBytesCallback, cancelled);
            return Files.size(targetZipFile);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(targetZipFile);
            } catch (IOException ignored) {
                // best effort cleanup
            }
            throw e;
        }
    }

    /**
     * Safely extracts a ZIP archive into {@code destinationDir}, rejecting any Zip-Slip path traversal entries.
     *
     * @return list of extracted file paths
     */
    public static List<Path> unzipArchive(Path zipFile, Path destinationDir) throws IOException {
        Path normalizedDest = destinationDir.toAbsolutePath().normalize();
        Files.createDirectories(normalizedDest);

        List<Path> extracted = new ArrayList<>();
        byte[] buffer = new byte[IO_BUFFER_BYTES];

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipFile), IO_BUFFER_BYTES))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path target = normalizedDest.resolve(entry.getName()).normalize();
                if (!target.startsWith(normalizedDest)) {
                    throw new IOException("Blocked unsafe zip entry outside target directory: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    if (target.getParent() != null) {
                        Files.createDirectories(target.getParent());
                    }
                    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(target), IO_BUFFER_BYTES)) {
                        int read;
                        while ((read = zis.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                    extracted.add(target);
                }
                zis.closeEntry();
            }
        }
        return extracted;
    }

    /**
     * Computes total uncompressed size of a directory tree (used for zipping progress estimation).
     */
    public static long computeDirectorySize(Path sourceDir) throws IOException {
        try (var paths = Files.walk(sourceDir)) {
            return paths.filter(Files::isRegularFile)
                    .mapToLong(p -> {
                        try {
                            return Files.size(p);
                        } catch (IOException e) {
                            return 0L;
                        }
                    })
                    .sum();
        }
    }
}
