package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.resolve.Devices;
import java.util.Optional;
import java.util.OptionalInt;
import picocli.CommandLine.Option;

/** The options of a device behind a router, given by the address of the router: {@code --network} and {@code --mac}. */
public final class RemoteOptions {

    @Option(names = "--network", paramLabel = "N",
            description = "With an address: the device is on this remote network, 1 to 65534, behind the router at "
                    + "the address.")
    private Integer network;

    @Option(names = "--mac", paramLabel = "HEX",
            description = "With --network: the MAC address of the device on the remote network, in hexadecimal.")
    private String mac;

    /** Called by picocli. */
    public RemoteOptions() {
        // nothing to set
    }

    /** The remote network and MAC, or empty when the options are not given. */
    Optional<Devices.Remote> remote() {
        return Devices.remote(network == null ? OptionalInt.empty() : OptionalInt.of(network), mac);
    }
}
