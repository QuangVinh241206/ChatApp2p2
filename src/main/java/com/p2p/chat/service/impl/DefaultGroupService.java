package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEvent;
import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.GroupRoom;
import com.p2p.chat.service.GroupService;
import com.p2p.chat.service.P2pNodeService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starter implementation of {@link GroupService}.
 * TODO [Backend]: Broadcast GROUP_INVITE/GROUP_SYNC over TCP and persist groups in MongoDB GroupRepository.
 */
public final class DefaultGroupService implements GroupService {

    private final P2pNodeService nodeService;
    private final AppEventBus eventBus;
    private final Map<String, GroupRoom> groups = new ConcurrentHashMap<>();

    public DefaultGroupService(P2pNodeService nodeService, AppEventBus eventBus) {
        this.nodeService = nodeService;
        this.eventBus = eventBus;
    }

    @Override
    public CompletableFuture<GroupRoom> createGroup(String groupName, List<String> memberPeerIds) {
        return CompletableFuture.supplyAsync(() -> {
            String myId = nodeService.getLocalPeer().peerId();
            Set<String> members = new LinkedHashSet<>();
            members.add(myId);
            if (memberPeerIds != null) {
                members.addAll(memberPeerIds);
            }
            GroupRoom group = new GroupRoom(
                    "grp-" + UUID.randomUUID().toString().substring(0, 8),
                    groupName,
                    myId,
                    new ArrayList<>(members),
                    Instant.now()
            );
            groups.put(group.groupId(), group);
            eventBus.publish(new AppEvent.GroupUpdatedEvent(group));
            return group;
        });
    }

    @Override
    public CompletableFuture<GroupRoom> invitePeers(String groupId, List<String> peerIds) {
        return CompletableFuture.supplyAsync(() -> {
            GroupRoom existing = groups.get(groupId);
            if (existing == null) {
                throw new IllegalArgumentException("Group not found: " + groupId);
            }
            Set<String> updatedMembers = new LinkedHashSet<>(existing.memberPeerIds());
            updatedMembers.addAll(peerIds);
            GroupRoom updated = new GroupRoom(
                    existing.groupId(),
                    existing.name(),
                    existing.creatorPeerId(),
                    new ArrayList<>(updatedMembers),
                    existing.createdAt()
            );
            groups.put(groupId, updated);
            eventBus.publish(new AppEvent.GroupUpdatedEvent(updated));
            return updated;
        });
    }

    @Override
    public CompletableFuture<Void> leaveGroup(String groupId) {
        return CompletableFuture.runAsync(() -> groups.remove(groupId));
    }

    @Override
    public CompletableFuture<List<GroupRoom>> getMyGroups() {
        return CompletableFuture.supplyAsync(() -> List.copyOf(groups.values()));
    }
}
