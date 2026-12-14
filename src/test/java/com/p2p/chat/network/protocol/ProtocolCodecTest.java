package com.p2p.chat.network.protocol;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProtocolCodecTest {

    @Test
    void roundTripPreservesTypeHeaderAndPayload() throws IOException {
        ProtocolFrame original = new ProtocolFrame(PacketType.FILE_CHUNK,
                "{\"transferId\":\"t-1\",\"chunkIndex\":7,\"note\":\"xin chào\"}", new byte[]{1, 2, 3, 4, 5});

        ProtocolFrame decoded = ProtocolCodec.read(streamOf(original.toBytes()));

        assertEquals(PacketType.FILE_CHUNK, decoded.type());
        assertEquals(original.headerJson(), decoded.headerJson());
        assertArrayEquals(original.binaryPayload(), decoded.binaryPayload());
    }

    @Test
    void wireLayoutUsesMagicAndFixedTypeCode() {
        byte[] raw = ProtocolFrame.of(PacketType.HELLO).toBytes();
        ByteBuffer buffer = ByteBuffer.wrap(raw);

        assertEquals(ProtocolFrame.MAGIC, buffer.getInt());
        assertEquals((byte) 0x10, buffer.get());
        assertEquals(2, buffer.getInt()); // "{}"
        assertEquals(ProtocolCodec.FIXED_OVERHEAD_BYTES + 2, raw.length);
    }

    @Test
    void consecutiveFramesInOneStreamAreSplitCorrectly() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        ProtocolCodec.write(out, ProtocolFrame.of(PacketType.HEARTBEAT));
        ProtocolCodec.write(out, new ProtocolFrame(PacketType.CHAT_TEXT, "{\"text\":\"a\"}", null));
        ProtocolCodec.write(out, new ProtocolFrame(PacketType.FILE_CHUNK, "{}", new byte[70_000]));

        DataInputStream in = streamOf(bytes.toByteArray());
        assertEquals(PacketType.HEARTBEAT, ProtocolCodec.read(in).type());
        assertEquals("{\"text\":\"a\"}", ProtocolCodec.read(in).headerJson());
        assertEquals(70_000, ProtocolCodec.read(in).binaryPayload().length);
        assertThrows(EOFException.class, () -> ProtocolCodec.read(in));
    }

    @Test
    void typedHeaderRoundTrip() throws IOException {
        HelloPayload hello = new HelloPayload("peer-1", "Alice", 9001, 9002, ProtocolCodec.PROTOCOL_VERSION, "1.0.0");
        ProtocolFrame decoded = ProtocolCodec.read(streamOf(ProtocolFrame.of(PacketType.HELLO, hello).toBytes()));

        assertEquals(hello, decoded.header(HelloPayload.class));
    }

    @Test
    void unknownHeaderFieldsAreIgnoredForForwardCompatibility() throws IOException {
        ProtocolFrame frame = new ProtocolFrame(PacketType.HELLO_REJECT, "{\"reason\":\"busy\",\"futureField\":42}", null);
        assertEquals("busy", frame.header(HelloRejectPayload.class).reason());
    }

    @Test
    void rejectsInvalidMagic() {
        byte[] raw = ProtocolFrame.of(PacketType.HEARTBEAT).toBytes();
        raw[0] = 0x00;
        assertThrows(ProtocolException.class, () -> ProtocolCodec.read(streamOf(raw)));
    }

    @Test
    void rejectsUnknownPacketType() {
        byte[] raw = ProtocolFrame.of(PacketType.HEARTBEAT).toBytes();
        raw[4] = (byte) 0xEE;
        assertThrows(ProtocolException.class, () -> ProtocolCodec.read(streamOf(raw)));
    }

    @Test
    void rejectsOversizedLengthFieldsWithoutAllocating() {
        ByteBuffer buffer = ByteBuffer.allocate(9);
        buffer.putInt(ProtocolFrame.MAGIC).put(PacketType.CHAT_TEXT.code()).putInt(ProtocolCodec.MAX_HEADER_BYTES + 1);
        assertThrows(ProtocolException.class, () -> ProtocolCodec.read(streamOf(buffer.array())));

        ByteBuffer negative = ByteBuffer.allocate(9);
        negative.putInt(ProtocolFrame.MAGIC).put(PacketType.CHAT_TEXT.code()).putInt(-5);
        assertThrows(ProtocolException.class, () -> ProtocolCodec.read(streamOf(negative.array())));
    }

    @Test
    void truncatedStreamThrowsEof() {
        byte[] raw = new ProtocolFrame(PacketType.CHAT_TEXT, "{\"text\":\"hello\"}", new byte[10]).toBytes();
        byte[] truncated = Arrays.copyOf(raw, raw.length - 3);
        assertThrows(EOFException.class, () -> ProtocolCodec.read(streamOf(truncated)));
    }

    @Test
    void datagramDecodeReportsTruncationAsProtocolError() {
        byte[] raw = ProtocolFrame.of(PacketType.DISCOVER_PING).toBytes();
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(raw, 0, raw.length - 1));
    }

    @Test
    void packetCodesAreUniqueAndResolvable() throws ProtocolException {
        for (PacketType type : PacketType.values()) {
            assertEquals(type, PacketType.fromCode(type.code()));
        }
    }

    private static DataInputStream streamOf(byte[] data) {
        return new DataInputStream(new ByteArrayInputStream(data));
    }
}
