package com.p2p.chat.service;

import com.p2p.chat.model.GroupRoom;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Manages P2P groups for multi-peer chat and file broadcasting/swarming.
 */
public interface GroupService {

    CompletableFuture<GroupRoom> createGroup(String groupName, List<String> memberPeerIds);

    CompletableFuture<GroupRoom> invitePeers(String groupId, List<String> peerIds);

    CompletableFuture<Void> leaveGroup(String groupId);

    CompletableFuture<List<GroupRoom>> getMyGroups();
}
