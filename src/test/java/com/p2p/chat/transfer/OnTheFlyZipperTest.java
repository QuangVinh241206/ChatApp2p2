package com.p2p.chat.transfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnTheFlyZipperTest {

    @Test
    void zipAndUnzipRoundTripPreservesTreeAndReportsProgress(@TempDir Path tempDir) throws IOException {
        Path source = Files.createDirectory(tempDir.resolve("project-bundle"));
        Files.writeString(source.resolve("readme.txt"), "Hello P2P Folder!");
        Path sub = Files.createDirectories(source.resolve("nested/deep"));
        Files.writeString(sub.resolve("config.json"), "{\"chunkSize\":65536}");

        Path archive = tempDir.resolve("bundle.zip");
        AtomicLong lastProgress = new AtomicLong(0L);
        long archiveSize = OnTheFlyZipper.zipDirectoryToFile(source, archive, lastProgress::set, () -> false);

        assertTrue(archiveSize > 0);
        assertTrue(lastProgress.get() > 0);
        assertTrue(Files.exists(archive));

        Path extractDir = tempDir.resolve("extracted");
        List<Path> extracted = OnTheFlyZipper.unzipArchive(archive, extractDir);

        assertEquals(2, extracted.size());
        assertEquals("Hello P2P Folder!", Files.readString(extractDir.resolve("project-bundle/readme.txt")));
        assertEquals("{\"chunkSize\":65536}", Files.readString(extractDir.resolve("project-bundle/nested/deep/config.json")));
    }

    @Test
    void cancelledZipDeletesPartialArchive(@TempDir Path tempDir) throws IOException {
        Path source = Files.createDirectory(tempDir.resolve("cancel-src"));
        Files.write(source.resolve("big.bin"), new byte[128 * 1024]);

        Path archive = tempDir.resolve("cancelled.zip");
        assertThrows(CancellationException.class, () ->
                OnTheFlyZipper.zipDirectoryToFile(source, archive, null, () -> true));
        assertFalse(Files.exists(archive));
    }

    @Test
    void unzipBlocksZipSlipTraversal(@TempDir Path tempDir) throws IOException {
        Path maliciousZip = tempDir.resolve("evil.zip");
        try (OutputStream os = Files.newOutputStream(maliciousZip);
             ZipOutputStream zos = new ZipOutputStream(os)) {
            zos.putNextEntry(new ZipEntry("../../escaped.txt"));
            zos.write("malicious".getBytes());
            zos.closeEntry();
        }

        Path dest = Files.createDirectory(tempDir.resolve("safe-dest"));
        assertThrows(IOException.class, () -> OnTheFlyZipper.unzipArchive(maliciousZip, dest));
    }
}
