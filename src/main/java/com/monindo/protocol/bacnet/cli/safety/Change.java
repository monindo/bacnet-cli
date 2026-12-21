package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyReference;
import java.util.Objects;
import java.util.Optional;

/**
 * One request that changes a device, planned before it is sent: what the dry run shows, what the confirmation asks,
 * and what the audit trail records.
 *
 * @param device the device
 * @param address the address of the device, when the client knows it
 * @param object the object
 * @param property the property, and its array index if any
 * @param priority the write priority, for a commandable property
 * @param before the value before the change, when it could be read
 * @param value the value to send; NULL relinquishes a command
 */
public record Change(DeviceIdentifier device, Optional<BACnetAddress> address, ObjectIdentifier object,
        PropertyReference property, Optional<Priority> priority, Optional<BACnetValue> before, BACnetValue value)
        implements Request {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public Change {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(value, "value");
    }
}
