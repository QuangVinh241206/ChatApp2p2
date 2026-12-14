package com.p2p.chat;

import com.p2p.chat.network.PacketType;
import com.p2p.chat.network.ProtocolFrame;
import com.p2p.chat.transfer.OnTheFlyZipper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolAndZipperTest {

    @Test
    void protocolFrameEncodesMagicAndPayloadLengths() {
        ProtocolFrame frame = new ProtocolFrame(
                PacketType.FILE_OFFER,
                "{\"fileName\":\"demo.zip\"}",
                new byte[]{1, 2, 3, 4}
        );

        byte[] raw = frame.toBytes();
        ByteBuffer buffer = ByteBuffer.wrap(raw);

        assertEquals(ProtocolFrame.MAGIC, buffer.getInt());
        assertEquals((byte) PacketType.FILE_OFFER.ordinal(), buffer.get());
        int headerLen = buffer.getInt();
        assertTrue(headerLen > 0);
        buffer.position(buffer.position() + headerLen);
        assertEquals(4, buffer.getInt());
    }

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
