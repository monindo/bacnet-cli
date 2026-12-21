package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One request that changes a device and is not a write of a property: an acknowledgement, a file write, a new or a
 * deleted object, a time synchronization, a communication control or a reinitialization. It never holds a secret: a
 * password is given to the sender, not to the action.
 *
 * @param device the device
 * @param address the address of the device, when the client knows it
 * @param service the name of the BACnet service, in lower case with hyphens: {@code reinitialize-device}
 * @param object the object of the request, if it has one
 * @param fields the parameters of the request, for the dry run and the audit trail: values of the JSON writer of the
 *        CLI, never a secret
 * @param summary what the request does, in a few words, for the confirmation: {@code reinitialize (warmstart)}
 */
public record Action(DeviceIdentifier device, Optional<BACnetAddress> address, String service,
        Optional<ObjectIdentifier> object, Map<String, Object> fields, String summary) implements Request {

    /**
     * Copies the fields.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public Action {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(object, "object");
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        Objects.requireNonNull(summary, "summary");
    }
}
