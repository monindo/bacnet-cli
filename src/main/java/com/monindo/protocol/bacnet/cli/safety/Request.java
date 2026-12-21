package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import java.util.Optional;

/**
 * One request that changes a device: a write of a property ({@link Change}) or another service ({@link Action}). The
 * safety gate shows it, asks for it, sends it and records it in the audit trail.
 */
public sealed interface Request permits Change, Action {

    /** The device. */
    DeviceIdentifier device();

    /** The address of the device, when the client knows it. */
    Optional<BACnetAddress> address();
}
