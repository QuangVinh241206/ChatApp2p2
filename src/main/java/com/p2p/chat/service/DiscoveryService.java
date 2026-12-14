package com.p2p.chat.service;

import com.p2p.chat.model.PeerInfo;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Local Radar service: discovers peers on the LAN via UDP broadcast/multicast beacons.
 */
public interface DiscoveryService {

    void startRadar();

    void stopRadar();

    CompletableFuture<List<PeerInfo>> scanNow();

    List<PeerInfo> getDiscoveredPeers();
}
