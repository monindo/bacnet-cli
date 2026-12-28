package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.cli.resolve.Peers;
import java.net.InetAddress;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Who may ask a simulated device for a change: IP addresses, or every node of the BACnet/SC hub. A node of a hub has no
 * IP address, and the hub authenticated it. Immutable.
 *
 * @param addresses the IP addresses
 * @param hub whether every node that the BACnet/SC hub accepts may do it; only with a BACnet/SC network
 */
public record Requesters(List<InetAddress> addresses, boolean hub) {

    /** The word of the options for {@link #hub}. */
    public static final String HUB = "secure-connect";
    /** Nobody. */
    public static final Requesters NONE = new Requesters(List.of(), false);

    /** Copies the list. */
    public Requesters {
        addresses = List.copyOf(addresses);
    }

    /**
     * Whether nobody is permitted.
     *
     * @return {@code true} without an address and without the hub
     */
    public boolean isEmpty() {
        return addresses.isEmpty() && !hub;
    }

    /** Whether the sender of a request is one of them. */
    boolean permits(BACnetAddress peer, OptionalInt gatewayNetwork) {
        return hub ? Peers.fromHub(peer, gatewayNetwork)
                : Peers.address(peer, gatewayNetwork).filter(addresses::contains).isPresent();
    }

    /** The line of the report. */
    String text() {
        return isEmpty() ? "refused" : hub ? "permitted from every node of the BACnet/SC hub"
                : "permitted from " + addresses.stream().map(InetAddress::getHostAddress)
                        .collect(Collectors.joining(", "));
    }
}
