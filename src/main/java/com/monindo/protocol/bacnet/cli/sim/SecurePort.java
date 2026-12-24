package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.ScNetworkPort;
import java.util.OptionalInt;

/**
 * The Network Port of a device that {@code sim} or {@code serve} puts on a BACnet/SC hub: the server of a BACnet/SC
 * node needs one. Its instance is 1, and its certificate files are the File objects 1 to 4. It has no store, so nobody
 * can change it from the network.
 */
public final class SecurePort {

    private static final String NAME = "SC port";

    private SecurePort() {
    }

    /**
     * Adds the port when the settings use BACnet/SC; does nothing for BACnet/IP and BACnet/IPv6. Call it for the
     * server on the local network only: a device behind a gateway has no BACnet/SC port.
     *
     * @param server the server of the node that the settings made
     * @param settings the settings of the local network
     * @param network the number of the local network; empty when it is not known
     */
    public static void add(BACnetServer.Builder server, NetworkSettings settings, OptionalInt network) {
        if (settings.secureConnect().isEmpty()) {
            return;
        }
        ScNetworkPort.Builder port = ScNetworkPort.builder(1, NAME).certificateFiles(1);
        network.ifPresent(port::networkNumber);
        server.networkPort(port.build());
    }
}
