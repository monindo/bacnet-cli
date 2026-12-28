package com.monindo.protocol.bacnet.cli.sim;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What {@code sim} simulates, after the checks of the command. Immutable.
 *
 * @param instance the device of the set, or the gateway device
 * @param name the device name, instead of the name of its Device row (one device only)
 * @param gateway with every device of the set behind a gateway: the gateway name, its network and the virtual network
 * @param allowWrite the requesters whose writes are permitted; nobody: every write is refused
 * @param vendorId the vendor identifier of the devices, 0 to 65535
 * @param generator how the analog inputs change, if they change
 * @param period the period of the generator
 * @param seed the start of the random sequence of the walk
 * @param stateDir where accepted writes are kept across restarts
 * @param anomalyReports whether the nodes write anomaly reports
 * @param alarms who has to do with the alarms
 * @param replay the values of the replay generator, empty for the other generators
 */
public record SimSettings(int instance, Optional<String> name, Optional<Gateway> gateway, Requesters allowWrite,
        int vendorId, Optional<Generator> generator, Duration period, long seed, Optional<Path> stateDir,
        boolean anomalyReports, SimAlarms alarms, List<Double> replay) {

    /** The Vendor_Name of each device. */
    public static final String VENDOR_NAME = "Simulator";
    /** The Model_Name of each device of an EDE set. */
    public static final String MODEL_NAME = "EDE simulator";
    /** The Model_Name of each device of a snapshot. */
    public static final String SNAPSHOT_MODEL_NAME = "Snapshot simulator";

    /**
     * Every device of the set behind a gateway.
     *
     * @param name the name of the gateway device
     * @param network the number of the network of the gateway, 1 to 65534
     * @param virtualNetwork the number of the network of the devices, 1 to 65534
     */
    public record Gateway(String name, int network, int virtualNetwork) {
    }

    /** Copies the list. */
    public SimSettings {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(allowWrite, "allowWrite");
        Objects.requireNonNull(generator, "generator");
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(stateDir, "stateDir");
        Objects.requireNonNull(alarms, "alarms");
        replay = List.copyOf(replay);
    }

    /** The gateway instance, when the devices are behind a gateway. */
    OptionalInt gatewayInstance() {
        return gateway.isPresent() ? OptionalInt.of(instance) : OptionalInt.empty();
    }
}
