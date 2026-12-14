package com.p2p.chat.network.tcp;

import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.protocol.ProtocolCodec;
import com.p2p.chat.network.protocol.ProtocolFrame;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A single TCP session with a remote peer.
 * <p>
 * Thread-safety: {@link #send} may be called from any thread (writes are serialized with a lock so frames never
 * interleave). Reading is done by exactly one virtual thread owned by {@link PeerConnectionManager}.
 */
public final class PeerConnection implements AutoCloseable {

    public enum Direction {
        /** The remote peer opened this connection to us. */
        INBOUND,
        /** We opened this connection to the remote peer. */
        OUTBOUND
    }

    private static final int STREAM_BUFFER_BYTES = 64 * 1024;

    private final Socket socket;
    private final Direction direction;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final ReentrantLock writeLock = new ReentrantLock();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile PeerInfo remotePeer;
    private volatile long lastReceivedAtMillis = System.currentTimeMillis();

    PeerConnection(Socket socket, Direction direction) throws IOException {
        this.socket = socket;
        this.direction = direction;
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), STREAM_BUFFER_BYTES));
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), STREAM_BUFFER_BYTES));
    }

    /**
     * Sends one frame. Blocks until the bytes are handed to the OS socket buffer.
     */
    public void send(ProtocolFrame frame) throws IOException {
        if (closed.get()) {
            throw new SocketException("Connection to " + describe() + " is closed");
        }
        writeLock.lock();
        try {
            ProtocolCodec.write(out, frame);
            out.flush();
        } finally {
            writeLock.unlock();
        }
    }

    ProtocolFrame read() throws IOException {
        ProtocolFrame frame = ProtocolCodec.read(in);
        lastReceivedAtMillis = System.currentTimeMillis();
        return frame;
    }

    void setReadTimeout(int millis) throws SocketException {
        socket.setSoTimeout(millis);
    }

    void setRemotePeer(PeerInfo peer) {
        this.remotePeer = peer;
    }

    public PeerInfo remotePeer() {
        return remotePeer;
    }

    public String peerId() {
        PeerInfo peer = remotePeer;
        return peer == null ? null : peer.peerId();
    }

    public Direction direction() {
        return direction;
    }

    public boolean isOpen() {
        return !closed.get() && !socket.isClosed();
    }

    public long lastReceivedAtMillis() {
        return lastReceivedAtMillis;
    }

    public SocketAddress remoteAddress() {
        return socket.getRemoteSocketAddress();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }

    String describe() {
        PeerInfo peer = remotePeer;
        String who = peer == null ? "?" : peer.displayName() + "/" + peer.peerId();
        return who + "@" + socket.getRemoteSocketAddress() + " (" + direction + ")";
    }

    @Override
    public String toString() {
        return "PeerConnection[" + describe() + "]";
    }
}
