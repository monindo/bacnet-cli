package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.util.Optional;

/**
 * One request that changes a device: a write of a property ({@link Change}), another service ({@link Action}), or a
 * request that names no device instance ({@link Announcement}). The safety gate shows it, asks for it, sends it and
 * records it in the audit trail.
 */
public sealed interface Request permits Change, Action, Announcement {

    /** The address that the request goes to, when the client knows it. */
    Optional<BACnetAddress> address();
}
