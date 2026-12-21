package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.node.BACnetNode;
import java.net.Inet4Address;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Makes the node builders of the clients and servers of one run: the data link part (BACnet/IP, BACnet/IPv6,
 * BACnet/SC, foreign-device registration). The caller adds the Device identity and the timeouts. Tests replace it with
 * a network in memory.
 */
public interface Network {

    /**
     * A node builder with its data link set from the settings.
     *
     * @param settings the network settings of the run
     * @return a new builder
     * @throws CliException with {@link ExitCode#USAGE} when the settings name no interface and no BACnet/SC hub
     */
    BACnetNode.Builder builder(NetworkSettings settings);

    /** BACnet over the sockets of the computer. */
    static Network udp() {
        return Network::udpBuilder;
    }

    private static BACnetNode.Builder udpBuilder(NetworkSettings s) {
        BACnetNode.Builder b = BACnetNode.builder();
        if (s.secureConnect().isPresent()) {
            return b.secureConnect(s.secureConnect().get());
        }
        if (s.bind().isEmpty()) {
            throw new CliException(ExitCode.USAGE, "no network interface chosen: give --bind <address> or --site "
                    + "<profile>. The interfaces of this computer:" + interfaces());
        }
        if (s.bind().get().isAnyLocalAddress()) {
            b.bindAllInterfaces();
        } else {
            b.bindAddress(s.bind().get());
        }
        b.port(s.port());
        s.broadcast().ifPresent(b::broadcastAddress);
        s.multicast().ifPresent(b::multicastGroup);
        s.broadcastPort().ifPresent(b::broadcastPort);
        s.foreignDevice().ifPresent(b::foreignDevice);
        return b;
    }

    /** One line for each IPv4 address of an interface that is up: the address and its broadcast address. */
    static String interfaces() {
        List<String> lines = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress a : ni.getInterfaceAddresses()) {
                    if (a.getAddress() instanceof Inet4Address v4) {
                        lines.add(System.lineSeparator() + "  " + ni.getName() + "  --bind " + v4.getHostAddress()
                                + (a.getBroadcast() == null ? "" : "  --broadcast "
                                + a.getBroadcast().getHostAddress()));
                    }
                }
            }
        } catch (SocketException e) {
            return System.lineSeparator() + "  (the interfaces cannot be listed: " + e.getMessage() + ")";
        }
        return lines.isEmpty() ? System.lineSeparator() + "  (no IPv4 interface is up)" : String.join("", lines);
    }
}
