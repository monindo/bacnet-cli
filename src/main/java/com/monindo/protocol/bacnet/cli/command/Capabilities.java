package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.output.Names;
import java.util.Optional;

/** What a device says it can do, from the bit strings of its Device object. */
final class Capabilities {

    private Capabilities() {
    }

    /**
     * Whether Protocol_Services_Supported has the bit of a service.
     *
     * @param services the value of Protocol_Services_Supported, if it was read
     * @param service the name of the service: {@code utc-time-synchronization}
     * @return the bit, or empty when the value was not read or is too short
     */
    static Optional<Boolean> executes(Optional<BACnetValue> services, String service) {
        long bit = Names.value(Names.Kind.SERVICES, service).orElseThrow(() -> new IllegalArgumentException(
                "not a service: " + service));
        if (services.isEmpty() || !(services.get() instanceof BACnetValue.BitString b) || bit >= b.length()) {
            return Optional.empty();
        }
        return Optional.of(b.get((int) bit));
    }
}
