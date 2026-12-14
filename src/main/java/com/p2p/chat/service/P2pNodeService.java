package com.p2p.chat.service;

import com.p2p.chat.model.PeerInfo;

import java.util.concurrent.CompletableFuture;

/**
 * Controls the local P2P node lifecycle (TCP server, local identity, manual peer connect).
 */
public interface P2pNodeService {

    CompletableFuture<Void> startNode();

    CompletableFuture<Void> stopNode();

    PeerInfo getLocalPeer();

    CompletableFuture<PeerInfo> connectManually(String host, int controlPort);

    boolean isRunning();
}
