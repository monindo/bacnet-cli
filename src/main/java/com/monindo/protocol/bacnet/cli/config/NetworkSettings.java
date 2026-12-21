package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The network settings of one run, after the order of precedence: option, environment, profile, default.
 *
 * @param bind the local address; empty when neither an option nor the profile chose one
 * @param port the UDP port
 * @param broadcast the broadcast address
 * @param broadcastPort the UDP port of broadcasts, when it is not {@code port}
 * @param multicast the IPv6 multicast group
 * @param foreignDevice the foreign-device registration
 * @param secureConnect the BACnet/SC settings; when present, the node uses BACnet/SC
 * @param timeout the APDU timeout
 * @param retries the retries of a confirmed request
 * @param anomalyReports whether the libraries report protocol anomalies on standard error
 */
public record NetworkSettings(Optional<InetAddress> bind, int port, Optional<InetAddress> broadcast,
        OptionalInt broadcastPort, Optional<InetAddress> multicast, Optional<ForeignDevice> foreignDevice,
        Optional<SecureConnect> secureConnect, Duration timeout, int retries, boolean anomalyReports) {

    /** The BACnet/IP port. */
    public static final int DEFAULT_PORT = 47808;

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public NetworkSettings {
        Objects.requireNonNull(bind, "bind");
        Objects.requireNonNull(broadcast, "broadcast");
        Objects.requireNonNull(broadcastPort, "broadcastPort");
        Objects.requireNonNull(multicast, "multicast");
        Objects.requireNonNull(foreignDevice, "foreignDevice");
        Objects.requireNonNull(secureConnect, "secureConnect");
        Objects.requireNonNull(timeout, "timeout");
    }

    /** Settings with only the defaults: no interface chosen. */
    public static NetworkSettings defaults() {
        return new NetworkSettings(Optional.empty(), DEFAULT_PORT, Optional.empty(), OptionalInt.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Limits.TIMEOUT, Limits.RETRIES, false);
    }
}
