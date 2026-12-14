package com.p2p.chat.network.tcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Listens for incoming peer sessions on the control port. Each accepted socket is served on its own
 * Java 22 virtual thread by {@link PeerConnectionManager#handleIncoming(Socket)}.
 */
public final class TcpControlServer {

    private static final Logger log = LoggerFactory.getLogger(TcpControlServer.class);
    private static final int BACKLOG = 128;

    private final int requestedPort;
    private final PeerConnectionManager connectionManager;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile ExecutorService executor;

    /**
     * @param port control port to bind; 0 picks a free ephemeral port (useful for tests)
     */
    public TcpControlServer(int port, PeerConnectionManager connectionManager) {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Invalid port " + port);
        }
        this.requestedPort = port;
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager");
    }

    /**
     * Binds the port and starts accepting connections.
     *
     * @return the actual bound port
     * @throws BindException if the port is already used (e.g. another instance on the same machine)
     */
    public synchronized int start() throws IOException {
        if (running.get()) {
            return serverSocket.getLocalPort();
        }
        ServerSocket socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(requestedPort), BACKLOG);
        } catch (BindException e) {
            socket.close();
            BindException friendly = new BindException("TCP control port " + requestedPort
                    + " is already in use. Set another port with P2P_TCP_PORT.");
            friendly.initCause(e);
            throw friendly;
        } catch (IOException e) {
            socket.close();
            throw e;
        }

        serverSocket = socket;
        executor = Executors.newVirtualThreadPerTaskExecutor();
        running.set(true);
        executor.submit(this::acceptLoop);
        log.info("P2P TCP control server listening on port {}", socket.getLocalPort());
        return socket.getLocalPort();
    }

    private void acceptLoop() {
        ServerSocket socket = serverSocket;
        while (running.get() && !socket.isClosed()) {
            try {
                Socket client = socket.accept();
                try {
                    executor.submit(() -> connectionManager.handleIncoming(client));
                } catch (RejectedExecutionException e) {
                    client.close();
                }
            } catch (IOException e) {
                if (running.get()) {
                    log.warn("Error accepting peer connection: {}", e.getMessage());
                }
            }
        }
    }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            serverSocket.close();
        } catch (IOException e) {
            log.warn("Error closing TCP control server: {}", e.getMessage());
        }
        executor.shutdownNow();
        log.info("P2P TCP control server stopped");
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getBoundPort() {
        ServerSocket socket = serverSocket;
        return socket != null && running.get() ? socket.getLocalPort() : -1;
    }
}
