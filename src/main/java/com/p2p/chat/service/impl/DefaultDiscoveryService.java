package com.p2p.chat.service.impl;

import com.p2p.chat.event.AppEventBus;
import com.p2p.chat.model.PeerInfo;
import com.p2p.chat.network.UdpRadarService;
import com.p2p.chat.service.DiscoveryService;
import com.p2p.chat.service.P2pNodeService;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Starter implementation of {@link DiscoveryService} backed by {@link UdpRadarService}.
 */
public final class DefaultDiscoveryService implements DiscoveryService {

    private final UdpRadarService radarService;
    private final P2pNodeService nodeService;
    @SuppressWarnings("unused")
    private final AppEventBus eventBus;

    public DefaultDiscoveryService(
            UdpRadarService radarService,
            P2pNodeService nodeService,
            AppEventBus eventBus
    ) {
        this.radarService = radarService;
        this.nodeService = nodeService;
        this.eventBus = eventBus;
    }

    @Override
    public void startRadar() {
        radarService.start(nodeService.getLocalPeer());
    }

    @Override
    public void stopRadar() {
        radarService.stop();
    }

    @Override
    public CompletableFuture<List<PeerInfo>> scanNow() {
        return CompletableFuture.supplyAsync(() -> {
            // TODO [Backend]: Send immediate UDP DISCOVER_PING burst and collect responses
            return radarService.getPeers();
        });
    }

    @Override
    public List<PeerInfo> getDiscoveredPeers() {
        return radarService.getPeers();
    }
}
