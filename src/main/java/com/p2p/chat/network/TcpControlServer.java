package com.p2p.chat.network;

import com.p2p.chat.config.AppConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Backend-owned TCP server accepting incoming P2P peer connections using Java 22 Virtual Threads.
 * TODO [Backend]: Implement ProtocolFrame stream decoding and dispatch to Chat/Transfer/Group handlers.
 */
public final class TcpControlServer {

    private static final Logger log = LoggerFactory.getLogger(TcpControlServer.class);

    private final AppConfig config;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private ExecutorService virtualExecutor;

    public TcpControlServer(AppConfig config) {
        this.config = config;
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        this.virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.serverSocket = new ServerSocket(config.getControlPort());
        log.info("P2P TCP Control Server listening on port {}", config.getControlPort());

        virtualExecutor.submit(() -> {
            while (running.get() && !serverSocket.isClosed()) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    virtualExecutor.submit(() -> handlePeerConnection(clientSocket));
                } catch (IOException e) {
                    if (running.get()) {
                        log.warn("Error accepting P2P TCP connection: {}", e.getMessage());
                    }
                }
            }
        });
    }

    private void handlePeerConnection(Socket socket) {
        try (socket) {
            log.debug("Accepted peer connection from {}", socket.getRemoteSocketAddress());
            // TODO [Backend]: Read ProtocolFrame packets in a loop and route by PacketType
        } catch (IOException e) {
            log.debug("Peer connection closed: {}", e.getMessage());
        }
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException e) {
            log.warn("Error closing TCP Control Server: {}", e.getMessage());
        }
        if (virtualExecutor != null) {
            virtualExecutor.close();
        }
        log.info("P2P TCP Control Server stopped.");
    }

    public boolean isRunning() {
        return running.get();
    }
}
