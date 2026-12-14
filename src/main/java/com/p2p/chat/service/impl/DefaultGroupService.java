package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.PeerDirectory;
import com.p2p.chat.network.protocol.GroupPayloads.GroupLeave;
import com.p2p.chat.network.protocol.GroupPayloads.GroupSync;
import com.p2p.chat.network.protocol.PacketType;
import com.p2p.chat.network.protocol.ProtocolFrame;
import com.p2p.chat.network.tcp.PeerConnection;
import com.p2p.chat.network.tcp.PeerConnectionManager;
import com.p2p.chat.service.GroupService;
import com.p2p.chat.service.P2pNodeService;
import com.p2p.chat.storage.GroupRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Concrete Phase 3 implementation of {@link GroupService}.
 * Synchronizes group creation, invitations, membership updates, and departures over P2P TCP sockets.
 */
public final class DefaultGroupService implements GroupService {

    private static final Logger log = LoggerFactory.getLogger(DefaultGroupService.class);
    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("p2p-group-task").start(task);

    private final P2pNodeService nodeService;
    private final AppEventBus eventBus;
    private final PeerConnectionManager connectionManager;
    private final PeerDirectory peerDirectory;
    private final GroupRepository groupRepository;
    private final Map<String, GroupRoom> groups = new ConcurrentHashMap<>();

    public DefaultGroupService(
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory
    ) {
        this(nodeService, eventBus, connectionManager, peerDirectory, null);
    }

    public DefaultGroupService(
            P2pNodeService nodeService,
            AppEventBus eventBus,
            PeerConnectionManager connectionManager,
            PeerDirectory peerDirectory,
            GroupRepository groupRepository
    ) {
        this.nodeService = Objects.requireNonNull(nodeService, "nodeService");
        this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager");
        this.peerDirectory = Objects.requireNonNull(peerDirectory, "peerDirectory");
        this.groupRepository = groupRepository;

        registerProtocolHandlers();
    }

    @Override
    public CompletableFuture<GroupRoom> createGroup(String groupName, List<String> memberPeerIds) {
        return CompletableFuture.supplyAsync(() -> {
            if (groupName == null || groupName.isBlank()) {
                throw new IllegalArgumentException("Group name must not be blank");
            }
            String myId = nodeService.getLocalPeer().peerId();
            Set<String> members = new LinkedHashSet<>();
            members.add(myId);
            if (memberPeerIds != null) {
                for (String peerId : memberPeerIds) {
                    if (peerId != null && !peerId.isBlank()) {
                        members.add(peerId.trim());
                    }
                }
            }
            GroupRoom group = new GroupRoom(
                    "grp-" + UUID.randomUUID().toString().substring(0, 8),
                    groupName.trim(),
                    myId,
                    new ArrayList<>(members),
                    Instant.now()
            );
            groups.put(group.groupId(), group);
            if (groupRepository != null) {
                groupRepository.upsert(group);
            }
            eventBus.publish(new AppEvent.GroupUpdatedEvent(group));

            ProtocolFrame inviteFrame = ProtocolFrame.of(PacketType.GROUP_INVITE, toSyncPayload(group));
            fanOutToPeers(remoteMembers(group, myId), inviteFrame);

            log.info("Created P2P group '{}' ({}) with {} member(s)",
                    group.name(), group.groupId(), group.memberPeerIds().size());
            return group;
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<GroupRoom> invitePeers(String groupId, List<String> peerIds) {
        return CompletableFuture.supplyAsync(() -> {
            GroupRoom existing = groups.get(groupId);
            if (existing == null) {
                throw new IllegalArgumentException("Group not found: " + groupId);
            }
            String myId = nodeService.getLocalPeer().peerId();
            Set<String> previousMembers = new LinkedHashSet<>(existing.memberPeerIds());
            Set<String> updatedMembers = new LinkedHashSet<>(previousMembers);
            Set<String> newlyAdded = new LinkedHashSet<>();

            if (peerIds != null) {
                for (String peerId : peerIds) {
                    if (peerId != null && !peerId.isBlank() && updatedMembers.add(peerId.trim())) {
                        newlyAdded.add(peerId.trim());
                    }
                }
            }

            GroupRoom updated = new GroupRoom(
                    existing.groupId(),
                    existing.name(),
                    existing.creatorPeerId(),
                    new ArrayList<>(updatedMembers),
                    existing.createdAt()
            );
            groups.put(groupId, updated);
            if (groupRepository != null) {
                groupRepository.upsert(updated);
            }
            eventBus.publish(new AppEvent.GroupUpdatedEvent(updated));

            GroupSync syncPayload = toSyncPayload(updated);
            if (!newlyAdded.isEmpty()) {
                fanOutToPeers(newlyAdded, ProtocolFrame.of(PacketType.GROUP_INVITE, syncPayload));
            }
            List<String> existingRemotes = previousMembers.stream()
                    .filter(id -> !id.equals(myId))
                    .toList();
            if (!existingRemotes.isEmpty()) {
                fanOutToPeers(existingRemotes, ProtocolFrame.of(PacketType.GROUP_SYNC, syncPayload));
            }
            return updated;
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<Void> leaveGroup(String groupId) {
        return CompletableFuture.runAsync(() -> {
            GroupRoom removed = groups.remove(groupId);
            if (groupRepository != null) {
                groupRepository.deleteById(groupId);
            }
            if (removed == null) {
                return;
            }
            PeerInfo me = nodeService.getLocalPeer();
            List<String> recipients = remoteMembers(removed, me.peerId());
            ProtocolFrame leaveFrame = ProtocolFrame.of(
                    PacketType.GROUP_LEAVE,
                    new GroupLeave(groupId, me.peerId(), me.displayName())
            );
            fanOutToPeers(recipients, leaveFrame);
            log.info("Left P2P group '{}' ({})", removed.name(), groupId);
        }, VIRTUAL);
    }

    @Override
    public CompletableFuture<List<GroupRoom>> getMyGroups() {
        return CompletableFuture.supplyAsync(() -> {
            if (groupRepository != null) {
                for (GroupRoom persisted : groupRepository.findAll()) {
                    groups.putIfAbsent(persisted.groupId(), persisted);
                }
            }
            return List.copyOf(groups.values());
        }, VIRTUAL);
    }

    // ------------------------------------------------------------------ backend helpers for Chat & File fan-out

    public Optional<GroupRoom> findGroup(String groupId) {
        return Optional.ofNullable(groups.get(groupId));
    }

    /**
     * Returns all member peer IDs of {@code groupId} excluding the local node.
     */
    public List<String> getRemoteMemberPeerIds(String groupId) {
        GroupRoom group = groups.get(groupId);
        if (group == null) {
            return List.of();
        }
        return remoteMembers(group, nodeService.getLocalPeer().peerId());
    }

    // ------------------------------------------------------------------ incoming protocol handlers

    private void registerProtocolHandlers() {
        connectionManager.registerHandler(PacketType.GROUP_INVITE, this::onGroupSyncOrInvite);
        connectionManager.registerHandler(PacketType.GROUP_SYNC, this::onGroupSyncOrInvite);
        connectionManager.registerHandler(PacketType.GROUP_LEAVE, this::onGroupLeave);
    }

    private void onGroupSyncOrInvite(PeerConnection from, ProtocolFrame frame) throws Exception {
        GroupSync sync = frame.header(GroupSync.class);
        if (sync == null || sync.groupId() == null || sync.name() == null) {
            return;
        }
        String myId = nodeService.getLocalPeer().peerId();
        Set<String> members = new LinkedHashSet<>(sync.memberPeerIds());
        members.add(myId);
        if (from.peerId() != null) {
            members.add(from.peerId());
        }

        GroupRoom room = new GroupRoom(
                sync.groupId(),
                sync.name(),
                sync.creatorPeerId(),
                new ArrayList<>(members),
                sync.createdAt() != null ? sync.createdAt() : Instant.now()
        );
        groups.put(room.groupId(), room);
        if (groupRepository != null) {
            groupRepository.upsert(room);
        }
        eventBus.publish(new AppEvent.GroupUpdatedEvent(room));
        log.info("Synced P2P group '{}' ({}) from {} ({} members)",
                room.name(), room.groupId(), from.peerId(), room.memberPeerIds().size());
    }

    private void onGroupLeave(PeerConnection from, ProtocolFrame frame) throws Exception {
        GroupLeave leave = frame.header(GroupLeave.class);
        if (leave == null || leave.groupId() == null) {
            return;
        }
        String leavingId = leave.leavingPeerId() != null ? leave.leavingPeerId() : from.peerId();
        GroupRoom updated = groups.computeIfPresent(leave.groupId(), (id, existing) -> {
            List<String> remaining = existing.memberPeerIds().stream()
                    .filter(member -> !member.equals(leavingId))
                    .toList();
            return new GroupRoom(
                    existing.groupId(),
                    existing.name(),
                    existing.creatorPeerId(),
                    remaining,
                    existing.createdAt()
            );
        });
        if (updated != null) {
            if (groupRepository != null) {
                groupRepository.upsert(updated);
            }
            eventBus.publish(new AppEvent.GroupUpdatedEvent(updated));
            log.info("Peer {} left group '{}' ({})", leavingId, updated.name(), updated.groupId());
        }
    }

    // ------------------------------------------------------------------ internals

    private void fanOutToPeers(Collection<String> peerIds, ProtocolFrame frame) {
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String peerId : peerIds) {
            futures.add(CompletableFuture.runAsync(() -> sendBestEffort(peerId, frame), VIRTUAL));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
    }

    private void sendBestEffort(String peerId, ProtocolFrame frame) {
        try {
            Optional<PeerConnection> existing = connectionManager.getConnection(peerId);
            if (existing.isPresent()) {
                existing.get().send(frame);
                return;
            }
            Optional<PeerInfo> known = peerDirectory.find(peerId);
            if (known.isPresent()) {
                connectionManager.getOrConnect(known.get()).send(frame);
                return;
            }
            log.debug("Skipping {} to offline/unknown group member {}", frame.type(), peerId);
        } catch (IOException e) {
            log.warn("Failed sending {} to group member {}: {}", frame.type(), peerId, e.getMessage());
        }
    }

    private static List<String> remoteMembers(GroupRoom group, String localPeerId) {
        return group.memberPeerIds().stream()
                .filter(id -> !id.equals(localPeerId))
                .toList();
    }

    private static GroupSync toSyncPayload(GroupRoom group) {
        return new GroupSync(
                group.groupId(),
                group.name(),
                group.creatorPeerId(),
                group.memberPeerIds(),
                group.createdAt()
        );
    }
}
