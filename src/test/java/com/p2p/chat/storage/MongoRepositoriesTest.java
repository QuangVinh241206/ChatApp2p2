package com.p2p.chat.storage;

import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.MessageType;
import com.p2p.chat.model.TransferDirection;
import com.p2p.chat.model.TransferHistoryRecord;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.transfer.TransferCheckpoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MongoRepositoriesTest {

    private MongoConnectionManager liveManager;

    @AfterEach
    void tearDown() {
        if (liveManager != null) {
            if (liveManager.isConnected() && liveManager.getDatabase() != null) {
                liveManager.getDatabase().drop();
            }
            liveManager.close();
        }
    }

    @Test
    void repositoriesDegradeGracefullyWhenMongoIsOffline() {
        MongoConnectionManager offline = new MongoConnectionManager("mongodb://127.0.0.1:27017", "unused");
        assertFalse(offline.isConnected());

        MongoChatRepository chats = new MongoChatRepository(offline);
        MongoGroupRepository groups = new MongoGroupRepository(offline);
        MongoTransferHistoryRepository history = new MongoTransferHistoryRepository(offline);
        MongoTransferCheckpointRepository checkpoints = new MongoTransferCheckpointRepository(offline);

        assertTrue(chats.findByConversation("conv-1", 10).isEmpty());
        assertTrue(groups.findAll().isEmpty());
        assertTrue(history.search("demo", null, null, 10).isEmpty());
        assertTrue(checkpoints.findByTransferId("tx-1").isEmpty());
    }

    @Test
    void allFourRepositoriesPerformCrudAgainstLiveDockerMongoDb() {
        String testDb = "chatapp_p2p_test_" + UUID.randomUUID().toString().substring(0, 8);
        liveManager = new MongoConnectionManager("mongodb://localhost:27017", testDb);
        Assumptions.assumeTrue(liveManager.connect(), "Skipping live MongoDB test: local Docker MongoDB not running");

        // 1. ChatRepository
        MongoChatRepository chatRepo = new MongoChatRepository(liveManager);
        Instant t1 = Instant.now().minusSeconds(5);
        Instant t2 = Instant.now();
        chatRepo.save(new ChatMessage("m1", "peer-bob", false, "alice", "Alice",
                MessageType.TEXT, "First message", null, null, 0L, 0, null, t1));
        chatRepo.save(new ChatMessage("m2", "peer-bob", false, "bob", "Bob",
                MessageType.TEXT, "Second message", null, null, 0L, 0, null, t2));

        List<ChatMessage> msgs = chatRepo.findByConversation("peer-bob", 10);
        assertEquals(2, msgs.size());
        assertEquals("First message", msgs.get(0).textContent());
        assertEquals("Second message", msgs.get(1).textContent());

        // 2. GroupRepository
        MongoGroupRepository groupRepo = new MongoGroupRepository(liveManager);
        GroupRoom room = new GroupRoom("grp-1", "Backend Team", "alice", List.of("alice", "bob"), t1);
        groupRepo.upsert(room);
        Optional<GroupRoom> loadedGroup = groupRepo.findById("grp-1");
        assertTrue(loadedGroup.isPresent());
        assertEquals("Backend Team", loadedGroup.get().name());
        assertEquals(2, loadedGroup.get().memberPeerIds().size());
        groupRepo.deleteById("grp-1");
        assertTrue(groupRepo.findById("grp-1").isEmpty());

        // 3. TransferHistoryRepository
        MongoTransferHistoryRepository historyRepo = new MongoTransferHistoryRepository(liveManager);
        historyRepo.save(new TransferHistoryRecord(
                "rec-1", "tx-1", "peer-bob", "Bob", false, TransferDirection.SEND,
                "archive.zip", 4096L, true, TransferStatus.COMPLETED,
                "/downloads/archive.zip", "sha1", 2048.0, t1, t2
        ));
        historyRepo.save(new TransferHistoryRecord(
                "rec-2", "tx-2", "peer-carol", "Carol", false, TransferDirection.RECEIVE,
                "photo.png", 1024L, false, TransferStatus.FAILED,
                "/downloads/photo.png", "sha2", 0.0, t2, t2
        ));

        assertEquals(2, historyRepo.search(null, null, null, 10).size());
        assertEquals(1, historyRepo.search("archive", TransferDirection.SEND, TransferStatus.COMPLETED, 10).size());
        assertEquals(1, historyRepo.search("carol", null, TransferStatus.FAILED, 10).size());
        historyRepo.deleteById("rec-1");
        assertEquals(1, historyRepo.search(null, null, null, 10).size());
        historyRepo.clearAll();
        assertTrue(historyRepo.search(null, null, null, 10).isEmpty());

        // 4. TransferCheckpointRepository
        MongoTransferCheckpointRepository cpRepo = new MongoTransferCheckpointRepository(liveManager);
        BitSet bits = new BitSet();
        bits.set(0, 4);
        cpRepo.upsert(new TransferCheckpoint(
                "tx-cp-1", "movie.mp4", 10_000_000L, 65536, 153, "sha-movie",
                false, "/temp/tx-cp-1.part", TransferCheckpoint.encodeBitSet(bits), t2
        ));
        Optional<TransferCheckpoint> loadedCp = cpRepo.findByTransferId("tx-cp-1");
        assertTrue(loadedCp.isPresent());
        assertEquals(4, loadedCp.get().toBitSet().cardinality());
        assertEquals(1, cpRepo.findAll().size());
        cpRepo.deleteByTransferId("tx-cp-1");
        assertTrue(cpRepo.findByTransferId("tx-cp-1").isEmpty());
    }
}
