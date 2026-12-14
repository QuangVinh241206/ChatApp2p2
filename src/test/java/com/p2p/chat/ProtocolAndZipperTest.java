package com.p2p.chat;

import com.p2p.chat.transfer.OnTheFlyZipper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolAndZipperTest {

    @Test
    void onTheFlyZipperCompressesNestedDirectory(@TempDir Path tempDir) throws IOException {
        Path root = Files.createDirectory(tempDir.resolve("sample-folder"));
        Files.writeString(root.resolve("notes.txt"), "hello p2p");
        Path nested = Files.createDirectory(root.resolve("sub"));
        Files.writeString(nested.resolve("data.json"), "{\"ok\":true}");

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        long rawBytes = OnTheFlyZipper.zipDirectory(root, baos);

        assertTrue(rawBytes > 0);

        boolean foundNotes = false;
        boolean foundNested = false;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().endsWith("notes.txt")) {
                    foundNotes = true;
                }
                if (entry.getName().endsWith("sub/data.json")) {
                    foundNested = true;
                }
            }
        }
        assertTrue(foundNotes);
        assertTrue(foundNested);
    }
}
