package com.p2p.chat.storage;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.p2p.chat.config.AppConfig;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * Manages the MongoDB client connection with a short server-selection timeout
 * so the P2P desktop client remains responsive even if MongoDB is offline.
 */
public final class MongoConnectionManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MongoConnectionManager.class);

    private final String mongoUri;
    private final String databaseName;
    private MongoClient client;
    private MongoDatabase database;
    private volatile boolean connected;

    public MongoConnectionManager(AppConfig config) {
        this(config.getMongoUri(), config.getMongoDatabase());
    }

    public MongoConnectionManager(String mongoUri, String databaseName) {
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    public boolean connect() {
        try {
            MongoClientSettings settings = MongoClientSettings.builder()
                    .applyConnectionString(new ConnectionString(mongoUri))
                    .applyToClusterSettings(b -> b.serverSelectionTimeout(2, TimeUnit.SECONDS))
                    .build();
            client = MongoClients.create(settings);
            database = client.getDatabase(databaseName);
            database.runCommand(new Document("ping", 1));
            connected = true;
            log.info("Connected to MongoDB database '{}'", databaseName);
        } catch (Exception e) {
            connected = false;
            log.warn("MongoDB unavailable ({}). Running in degraded/in-memory mode until configured.", e.getMessage());
        }
        return connected;
    }

    public MongoDatabase getDatabase() {
        return database;
    }

    public boolean isConnected() {
        return connected;
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
            connected = false;
        }
    }
}
