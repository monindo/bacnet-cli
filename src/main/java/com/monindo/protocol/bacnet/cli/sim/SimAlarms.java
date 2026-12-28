package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
import java.util.List;
import java.util.Objects;

/**
 * Who has to do with the alarms of a simulation. With {@link #NONE}, no notification leaves, and nobody on the network
 * acknowledges an alarm or changes a recipient. Immutable.
 *
 * @param sendTo the recipients that each Notification Class gets
 * @param keepRecipients whether the recipients of the snapshot stay; a broadcast recipient never does
 * @param acknowledgeFrom the requesters that may acknowledge an alarm
 * @param recipientsFrom the requesters that may change the recipients
 * @param acceptEvents whether the Event Logs and the Notification Forwarders take the notifications of other devices
 */
public record SimAlarms(List<Recipient> sendTo, boolean keepRecipients, Requesters acknowledgeFrom,
        Requesters recipientsFrom, boolean acceptEvents) {

    /** Nobody. */
    public static final SimAlarms NONE = new SimAlarms(List.of(), false, Requesters.NONE, Requesters.NONE, false);

    /** Copies the list. */
    public SimAlarms {
        sendTo = List.copyOf(sendTo);
        Objects.requireNonNull(acknowledgeFrom, "acknowledgeFrom");
        Objects.requireNonNull(recipientsFrom, "recipientsFrom");
    }

    /** The destinations of {@link #sendTo}: each transition, at each time, without confirmation. */
    List<Destination> destinations() {
        return sendTo.stream().map(r -> new Destination(new DaysOfWeek(true, true, true, true, true, true, true),
                new BACnetValue.Time(0, 0, 0, 0), new BACnetValue.Time(23, 59, 59, 99), r, 0, false,
                EventTransitions.ALL)).toList();
    }
}
