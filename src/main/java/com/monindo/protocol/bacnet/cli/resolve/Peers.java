package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

/** The senders of requests, as a device of {@code serve} or {@code sim} sees them. */
public final class Peers {

    private Peers() {
    }

    /**
     * Whether a peer is a node of the BACnet/SC network of the device. A device behind the gateway sees such a node on
     * the network of the gateway. A device on another network, behind a router, is not a node of the hub.
     *
     * @param peer the sender
     * @param gatewayNetwork the number of the network of the gateway, or empty without a gateway
     * @return whether the hub accepted the sender; it has a meaning only when the local network is BACnet/SC
     */
    public static boolean fromHub(BACnetAddress peer, OptionalInt gatewayNetwork) {
        return gatewayNetwork.isPresent() ? peer.network() == gatewayNetwork.getAsInt()
                : peer.isSecureConnect() && !peer.isRemote();
    }

    /**
     * The IP address that a request came from, as the server finds it for a write: a local peer, or, for a device
     * behind the gateway, a sender on the network of the gateway. Empty for every other peer: the address of a router
     * says nothing about the sender behind it.
     *
     * @param peer the sender
     * @param gatewayNetwork the number of the network of the gateway, or empty without a gateway
     * @return the IP address, or empty
     */
    public static Optional<InetAddress> address(BACnetAddress peer, OptionalInt gatewayNetwork) {
        if (!peer.isRemote()) {
            return Optional.ofNullable(peer.socketAddress()).map(InetSocketAddress::getAddress);
        }
        byte[] mac = peer.mac();
        if (mac.length != 6 || gatewayNetwork.isEmpty() || gatewayNetwork.getAsInt() != peer.network()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByAddress(Arrays.copyOf(mac, 4)));
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
    }
}
