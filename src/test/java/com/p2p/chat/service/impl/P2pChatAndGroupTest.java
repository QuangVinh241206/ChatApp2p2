package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.ChatMessage;
import com.p2p.chat.model.FileTransferTask;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.MessageType;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.model.TransferStatus;
import com.p2p.chat.network.LocalIdentity;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.network.tcp.TcpControlServer;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.transfer.ChunkTransferEngine;
import com.p2p.chat.transfer.TransferCheckpointStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class P2pChatAndGroupTest {

    private final List<TestNode> nodes = new ArrayList<>();

    private record TestNode(
            String id,
            LocalIdentity identity,
            AppEventBus bus,
            PeerDirectory directory,
            PeerConnectionManager connections,
            TcpControlServer server,
            DefaultGroupService groups,
            DefaultChatService chat,
            ChunkTransferEngine transferEngine,
            DefaultFileTransferService transfers,
            Path downloadDir,
            int port,
            BlockingQueue<ChatMessage> messages,
            BlockingQueue<GroupRoom> groupUpdates,
            BlockingQueue<FileTransferTask> transferUpdates
    ) {
        void close() {
            transferEngine.close();
            connections.close();
            server.stop();
        }
    }

    private TestNode startNode(String id, String name, Path root, long maxImageBytes) throws IOException {
        Path downloadDir = Files.createDirectories(root.resolve(id + "-downloads"));
        Path tempDir = Files.createDirectories(root.resolve(id + "-temp"));

        AppEventBus bus = new AppEventBus();
        BlockingQueue<ChatMessage> messages = new LinkedBlockingQueue<>();
        BlockingQueue<GroupRoom> groupUpdates = new LinkedBlockingQueue<>();
        BlockingQueue<FileTransferTask> transferUpdates = new LinkedBlockingQueue<>();
        bus.subscribe(AppEvent.MessageReceivedEvent.class, e -> messages.add(e.message()));
        bus.subscribe(AppEvent.GroupUpdatedEvent.class, e -> groupUpdates.add(e.group()));
        bus.subscribe(AppEvent.TransferUpdatedEvent.class, e -> transferUpdates.add(e.task()));

        LocalIdentity identity = new LocalIdentity(id, name, "127.0.0.1", 0, 0);
        PeerDirectory directory = new PeerDirectory(
                p -> bus.publish(new AppEvent.PeerDiscoveredEvent(p)),
                lost -> bus.publish(new AppEvent.PeerLostEvent(lost))
        );
        PeerConnectionManager connMgr = new PeerConnectionManager(identity, directory, 2_000, 3_000);
        connMgr.start();
        TcpControlServer server = new TcpControlServer(0, connMgr);
        int port = server.start();
        identity.updateBoundPorts(port, port + 1);

        P2pNodeService stubNodeService = new P2pNodeService() {
            @Override
            public CompletableFuture<Void> startNode() {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> stopNode() {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public PeerInfo getLocalPeer() {
                return identity.get();
            }

            @Override
            public CompletableFuture<PeerInfo> connectManually(String host, int controlPort) {
                return CompletableFuture.supplyAsync(() -> {
                    try {
                        return connMgr.connect(host, controlPort);
                    } catch (IOException e) {
                        throw new CompletionException(e);
                    }
                });
            }

            @Override
            public boolean isRunning() {
                return server.isRunning();
            }
        };

        DefaultGroupService groupService = new DefaultGroupService(stubNodeService, bus, connMgr, directory);
        DefaultChatService chatService = new DefaultChatService(
                new DefaultChatService.Options(downloadDir, maxImageBytes, 2 * 1024 * 1024L),
                stubNodeService, bus, connMgr, directory, groupService
        );
        ChunkTransferEngine transferEngine = new ChunkTransferEngine(
                new ChunkTransferEngine.Options(8 * 1024, 4, 2, 100, downloadDir, tempDir, false),
                bus, connMgr, directory, new TransferCheckpointStore(tempDir, null)
        );
        DefaultFileTransferService transferService = new DefaultFileTransferService(transferEngine, groupService);

        TestNode node = new TestNode(id, identity, bus, directory, connMgr, server, groupService, chatService,
                transferEngine, transferService, downloadDir, port, messages, groupUpdates, transferUpdates);
        nodes.add(node);
        return node;
    }

    @AfterEach
    void tearDown() {
        nodes.forEach(TestNode::close);
    }

    @Test
    void directChatSendsTextImageAndVoiceOverTcp(@TempDir Path tempDir) throws Exception {
        TestNode alice = startNode("alice", "Alice", tempDir, 1024 * 1024L);
        TestNode bob = startNode("bob", "Bob", tempDir, 1024 * 1024L);
        alice.connections().connect("127.0.0.1", bob.port());

        // 1. Text
        alice.chat().sendText("bob", false, "Xin chào Bob!").get(5, TimeUnit.SECONDS);
        ChatMessage bobText = await(bob.messages(), m -> m.type() == MessageType.TEXT);
        assertEquals("Xin chào Bob!", bobText.textContent());
        assertEquals("alice", bobText.conversationId());
        assertFalse(bobText.groupMessage());

        // 2. Inline image
        byte[] fakePng = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6};
        Path imgPath = tempDir.resolve("photo.png");
        Files.write(imgPath, fakePng);

        alice.chat().sendImage("bob", false, imgPath).get(5, TimeUnit.SECONDS);
        ChatMessage bobImg = await(bob.messages(), m -> m.type() == MessageType.IMAGE);
        assertEquals("photo.png", bobImg.attachmentName());
        assertArrayEquals(fakePng, Files.readAllBytes(Path.of(bobImg.attachmentPath())));

        // 3. Voice message
        byte[] fakeWav = new byte[512];
        fakeWav[0] = 'R';
        fakeWav[1] = 'I';
        fakeWav[2] = 'F';
        fakeWav[3] = 'F';
        Path voicePath = tempDir.resolve("clip.wav");
        Files.write(voicePath, fakeWav);

        alice.chat().sendVoice("bob", false, voicePath, 6).get(5, TimeUnit.SECONDS);
        ChatMessage bobVoice = await(bob.messages(), m -> m.type() == MessageType.VOICE);
        assertEquals(6, bobVoice.voiceDurationSeconds());
        assertArrayEquals(fakeWav, Files.readAllBytes(Path.of(bobVoice.attachmentPath())));
    }

    @Test
    void rejectsOversizedInlineImage(@TempDir Path tempDir) throws Exception {
        TestNode alice = startNode("alice", "Alice", tempDir, 1024L);
        TestNode bob = startNode("bob", "Bob", tempDir, 1024L);
        alice.connections().connect("127.0.0.1", bob.port());

        Path bigImg = tempDir.resolve("huge.png");
        Files.write(bigImg, new byte[2048]);

        assertThrows(Exception.class, () -> alice.chat().sendImage("bob", false, bigImg).get(5, TimeUnit.SECONDS));
    }

    @Test
    void groupSyncFanOutChatFileAndLeaveAcrossThreePeers(@TempDir Path tempDir) throws Exception {
        TestNode alice = startNode("alice", "Alice", tempDir, 1024 * 1024L);
        TestNode bob = startNode("bob", "Bob", tempDir, 1024 * 1024L);
        TestNode carol = startNode("carol", "Carol", tempDir, 1024 * 1024L);

        alice.connections().connect("127.0.0.1", bob.port());
        alice.connections().connect("127.0.0.1", carol.port());
        bob.connections().connect("127.0.0.1", carol.port());

        // 1. Alice creates group with Bob, then invites Carol
        GroupRoom group = alice.groups().createGroup("Team P2P", List.of("bob")).get(5, TimeUnit.SECONDS);
        GroupRoom bobInvited = await(bob.groupUpdates(), g -> g.groupId().equals(group.groupId()));
        assertEquals("Team P2P", bobInvited.name());

        alice.groups().invitePeers(group.groupId(), List.of("carol")).get(5, TimeUnit.SECONDS);
        GroupRoom carolInvited = await(carol.groupUpdates(), g -> g.groupId().equals(group.groupId()));
        assertTrue(carolInvited.memberPeerIds().containsAll(List.of("alice", "bob", "carol")));
        GroupRoom bobSynced = await(bob.groupUpdates(),
                g -> g.groupId().equals(group.groupId()) && g.memberPeerIds().contains("carol"));
        assertEquals(3, bobSynced.memberPeerIds().size());

        // 2. Group chat fan-out from Alice -> Bob & Carol
        alice.chat().sendText(group.groupId(), true, "Hello everyone in group!").get(5, TimeUnit.SECONDS);
        ChatMessage bobGroupMsg = await(bob.messages(),
                m -> m.groupMessage() && m.conversationId().equals(group.groupId()));
        ChatMessage carolGroupMsg = await(carol.messages(),
                m -> m.groupMessage() && m.conversationId().equals(group.groupId()));
        assertEquals("Hello everyone in group!", bobGroupMsg.textContent());
        assertEquals("Hello everyone in group!", carolGroupMsg.textContent());

        // 3. Group file fan-out from Alice -> Bob & Carol
        Path sharedFile = tempDir.resolve("slides.txt");
        Files.writeString(sharedFile, "P2P Group Presentation Content");
        List<FileTransferTask> tasks = alice.transfers()
                .sendPaths(group.groupId(), true, List.of(sharedFile))
                .get(5, TimeUnit.SECONDS);
        assertEquals(2, tasks.size());

        FileTransferTask bobReceived = await(bob.transferUpdates(), t -> t.status() == TransferStatus.COMPLETED);
        FileTransferTask carolReceived = await(carol.transferUpdates(), t -> t.status() == TransferStatus.COMPLETED);
        assertEquals("P2P Group Presentation Content", Files.readString(Path.of(bobReceived.sourceOrTargetPath())));
        assertEquals("P2P Group Presentation Content", Files.readString(Path.of(carolReceived.sourceOrTargetPath())));

        // 4. Carol leaves group -> Alice & Bob see Carol removed
        carol.groups().leaveGroup(group.groupId()).get(5, TimeUnit.SECONDS);
        GroupRoom aliceAfterLeave = await(alice.groupUpdates(),
                g -> g.groupId().equals(group.groupId()) && !g.memberPeerIds().contains("carol"));
        GroupRoom bobAfterLeave = await(bob.groupUpdates(),
                g -> g.groupId().equals(group.groupId()) && !g.memberPeerIds().contains("carol"));
        assertEquals(2, aliceAfterLeave.memberPeerIds().size());
        assertEquals(2, bobAfterLeave.memberPeerIds().size());
    }

    private static <T> T await(BlockingQueue<T> queue, Predicate<T> condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline) {
            T item = queue.poll(deadline - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (item != null && condition.test(item)) {
                return item;
            }
        }
        assertNotNull(null, "Expected event did not arrive in time");
        return null;
    }
}
