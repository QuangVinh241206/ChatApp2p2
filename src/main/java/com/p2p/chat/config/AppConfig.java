package com.p2p.chat.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Loads application configuration from classpath {@code application.properties},
 * optional local overrides ({@code application-local.properties}), and environment variables.
 */
public final class AppConfig {

    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    private final Properties properties = new Properties();

    public AppConfig() {
        loadClasspathProperties("/application.properties");
        loadLocalOverride(Path.of("application-local.properties"));
    }

    private void loadClasspathProperties(String resourcePath) {
        try (InputStream is = AppConfig.class.getResourceAsStream(resourcePath)) {
            if (is != null) {
                properties.load(is);
            }
        } catch (IOException e) {
            log.warn("Failed to load classpath config {}: {}", resourcePath, e.getMessage());
        }
    }

    private void loadLocalOverride(Path path) {
        if (Files.exists(path)) {
            try (InputStream is = Files.newInputStream(path)) {
                properties.load(is);
                log.info("Loaded local configuration override from {}", path.toAbsolutePath());
            } catch (IOException e) {
                log.warn("Failed to load local override {}: {}", path, e.getMessage());
            }
        }
    }

    public String getString(String key, String envVar, String defaultValue) {
        String env = envVar != null ? System.getenv(envVar) : null;
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        return properties.getProperty(key, defaultValue).trim();
    }

    public int getInt(String key, String envVar, int defaultValue) {
        String raw = getString(key, envVar, String.valueOf(defaultValue));
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            log.warn("Invalid integer config for {}='{}', using default {}", key, raw, defaultValue);
            return defaultValue;
        }
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String raw = properties.getProperty(key);
        return raw != null ? Boolean.parseBoolean(raw.trim()) : defaultValue;
    }

    public String getDisplayName() {
        String hostFallback = System.getProperty("user.name", "Peer");
        return getString("p2p.display.name", "P2P_DISPLAY_NAME", hostFallback);
    }

    public int getControlPort() {
        return getInt("p2p.tcp.control.port", "P2P_TCP_PORT", 9001);
    }

    public int getTransferPort() {
        return getInt("p2p.tcp.transfer.port", "P2P_FILE_PORT", 9002);
    }

    public int getDiscoveryPort() {
        return getInt("p2p.udp.discovery.port", "P2P_UDP_DISCOVERY_PORT", 9876);
    }

    public int getBroadcastIntervalMs() {
        return getInt("p2p.udp.broadcast.interval.ms", null, 2500);
    }

    public int getPeerTimeoutMs() {
        return getInt("p2p.peer.timeout.ms", null, 10000);
    }

    public int getChunkSizeBytes() {
        return getInt("transfer.chunk.size.bytes", "P2P_CHUNK_SIZE_BYTES", 65536);
    }

    public int getMaxConcurrentStreams() {
        return getInt("transfer.max.concurrent.streams", null, 4);
    }

    public int getAutoRecoveryMaxRetries() {
        return getInt("transfer.auto.recovery.max.retries", null, 5);
    }

    public int getAutoRecoveryBackoffMs() {
        return getInt("transfer.auto.recovery.backoff.ms", null, 2000);
    }

    public Path getDownloadDir() {
        return Path.of(getString("transfer.download.dir", "P2P_DOWNLOAD_DIR", "./received_files"));
    }

    public Path getTempDir() {
        return Path.of(getString("transfer.temp.dir", null, "./temp_transfers"));
    }

    public boolean isAutoUnzipFolders() {
        return getBoolean("transfer.auto.unzip.folders", false);
    }

    public String getMongoUri() {
        return getString("mongodb.uri", "MONGODB_URI", "mongodb://localhost:27017");
    }

    public String getMongoDatabase() {
        return getString("mongodb.database", "MONGODB_DATABASE", "chatapp_p2p");
    }
}
