package com.p2p.chat.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Helpers for picking the LAN address to advertise and the broadcast addresses used by the Local Radar.
 */
public final class NetworkUtils {

    private static final Logger log = LoggerFactory.getLogger(NetworkUtils.class);

    /** Adapters that are usually NOT the real LAN (VMs, containers, VPN tunnels...). */
    private static final List<String> VIRTUAL_HINTS = List.of(
            "virtual", "vmware", "vbox", "virtualbox", "hyper-v", "vethernet", "docker",
            "wsl", "tap", "tun", "bluetooth", "pseudo", "teredo", "zerotier", "tailscale"
    );

    private NetworkUtils() {
    }

    /**
     * Best-effort detection of the IPv4 address other peers on the LAN can reach.
     * Prefers physical adapters with a private (site-local) address and a broadcast domain.
     */
    public static Optional<InetAddress> findBestLocalIPv4() {
        InetAddress best = null;
        int bestScore = Integer.MIN_VALUE;
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                boolean virtual = nic.isVirtual() || looksVirtual(nic);
                for (InterfaceAddress ia : nic.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address address) || address.isLinkLocalAddress()) {
                        continue;
                    }
                    int score = 0;
                    if (address.isSiteLocalAddress()) {
                        score += 4;
                    }
                    if (!virtual) {
                        score += 4;
                    }
                    if (ia.getBroadcast() != null) {
                        score += 1;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        best = address;
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("Cannot enumerate network interfaces: {}", e.getMessage());
        }
        if (best != null) {
            return Optional.of(best);
        }
        try {
            return Optional.of(InetAddress.getLocalHost());
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
    }

    /**
     * All IPv4 broadcast addresses of active physical interfaces plus the limited broadcast 255.255.255.255.
     * Filters out virtual/VPN adapters (VMware, WSL, Hyper-V, Docker) when physical adapters exist so peers
     * on Windows do not bounce between multiple virtual subnet IPs.
     */
    public static Set<InetAddress> findBroadcastAddresses() {
        Set<InetAddress> physical = new LinkedHashSet<>();
        Set<InetAddress> virtual = new LinkedHashSet<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                boolean isVirtual = nic.isVirtual() || looksVirtual(nic);
                for (InterfaceAddress ia : nic.getInterfaceAddresses()) {
                    if (ia.getAddress() instanceof Inet4Address && ia.getBroadcast() != null) {
                        if (isVirtual) {
                            virtual.add(ia.getBroadcast());
                        } else {
                            physical.add(ia.getBroadcast());
                        }
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("Cannot enumerate broadcast addresses: {}", e.getMessage());
        }
        Set<InetAddress> result = physical.isEmpty() ? virtual : physical;
        try {
            result.add(InetAddress.getByAddress(new byte[]{(byte) 255, (byte) 255, (byte) 255, (byte) 255}));
        } catch (UnknownHostException ignored) {
            // cannot happen for a literal 4-byte address
        }
        return result;
    }

    private static boolean looksVirtual(NetworkInterface nic) {
        String text = (nic.getName() + " " + nic.getDisplayName()).toLowerCase(Locale.ROOT);
        return VIRTUAL_HINTS.stream().anyMatch(text::contains);
    }
}
