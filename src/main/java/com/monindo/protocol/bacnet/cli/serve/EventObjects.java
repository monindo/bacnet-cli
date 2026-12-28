package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.BufferReadyParameter;
import com.monindo.protocol.bacnet.type.ChangeOfStateParameter;
import com.monindo.protocol.bacnet.type.ChangeOfStatusFlagsParameter;
import com.monindo.protocol.bacnet.type.ChangeOfValueParameter;
import com.monindo.protocol.bacnet.type.CommandFailureParameter;
import com.monindo.protocol.bacnet.type.CovCriteria;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.EventParameter;
import com.monindo.protocol.bacnet.type.FloatingLimitParameter;
import com.monindo.protocol.bacnet.type.OutOfRangeParameter;
import com.monindo.protocol.bacnet.type.PropertyStates;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Makes the event part of the objects of the server. */
final class EventObjects {

    /** The priority of an object without its class; the reader refuses such a file. */
    private static final int PRIORITY = 127;

    private EventObjects() {
    }

    private static LocalObject.EventReporting reporting(EventSpec.Reporting r, EventType type) {
        return new LocalObject.EventReporting(r.notificationClass(), r.event() ? NotifyType.EVENT : NotifyType.ALARM,
                type, r.transitions(), EventTransitions.NONE, PRIORITY, PRIORITY, PRIORITY);
    }

    /** Adds the alarm of a point. */
    static void alarm(LocalObject.Builder b, Point p, EventSpec.Alarm a) {
        long delay = a.reporting().delay().toSeconds();
        switch (a.rule()) {
            case EventSpec.Limits l -> {
                float high = l.high().orElseGet(() -> l.low().orElseThrow());
                float low = l.low().orElse(high);
                b.eventReporting(reporting(a.reporting(), EventType.OUT_OF_RANGE)).outOfRange(
                        new LocalObject.OutOfRange(high, low, l.deadband(), l.high().isPresent(), l.low().isPresent(),
                                delay));
            }
            case EventSpec.States s -> b.eventReporting(reporting(a.reporting(), EventType.CHANGE_OF_STATE))
                    .changeOfState(new LocalObject.ChangeOfState(numbers(s.alarm()), numbers(s.fault()), delay));
            case EventSpec.Feedback f -> b.eventReporting(reporting(a.reporting(), EventType.COMMAND_FAILURE))
                    .commandFailure(delay);
            default -> throw new IllegalStateException("not an alarm of " + p.id());
        }
        a.reporting().delayNormal().ifPresent(d -> b.timeDelayNormal(d.toSeconds()));
    }

    private static List<Integer> numbers(List<BACnetValue> states) {
        return states.stream().map(EventObjects::number).toList();
    }

    private static int number(BACnetValue state) {
        return (int) (state instanceof BACnetValue.Enumerated e ? e.value() : ((BACnetValue.Unsigned) state).value());
    }

    /**
     * A first value that is no alarm, for an object with no value of its own: the start of {@code serve} must not send
     * an alarm before the source gives the first value. It looks at the limits and the states of the alarm of the
     * object and of the enrollments that watch it.
     *
     * @param d the device
     * @param p the object
     * @return the value, or empty when no limit and no state says anything about it
     */
    static Optional<BACnetValue> quiet(Device d, Point p) {
        float low = p.min().orElse(-Float.MAX_VALUE);
        float high = p.max().orElse(Float.MAX_VALUE);
        boolean limited = false;
        List<BACnetValue> bad = new ArrayList<>();
        for (Point x : d.objects()) {
            EventSpec.Rule rule = switch (x.event().orElse(null)) {
                case EventSpec.Alarm a when x.id().equals(p.id()) -> a.rule();
                case EventSpec.Watch w when w.object().equals(p.id()) -> w.rule();
                case null, default -> null;
            };
            if (rule instanceof EventSpec.Limits l && l.setpoint().isEmpty()) {
                limited = true;
                low = Math.max(low, l.low().orElse(low));
                high = Math.min(high, l.high().orElse(high));
            } else if (rule instanceof EventSpec.States s) {
                bad.addAll(x.id().equals(p.id()) ? s.alarm() : EventSpecReader.states(x, p, s));
                bad.addAll(s.fault());
            }
        }
        if (limited) {
            return Optional.of(new BACnetValue.Real(low > 0 ? low : Math.min(high, 0)));
        }
        if (bad.isEmpty()) {
            return Optional.empty();
        }
        return (p.binary() ? Stream.of(new BACnetValue.Enumerated(0), new BACnetValue.Enumerated(1))
                : IntStream.rangeClosed(1, p.states().size()).mapToObj(BACnetValue.Unsigned::new))
                .map(BACnetValue.class::cast).filter(v -> !bad.contains(v)).findFirst();
    }

    /** The object of a point that exists for events. */
    static LocalObject.Builder builder(Device d, Point p) {
        int n = p.id().instance();
        String name = p.name();
        LocalObject.Builder b = switch (p.event().orElseThrow()) {
            case EventSpec.NotificationClass c -> LocalObject.notificationClass(n, name)
                    .priorities(c.priorities().get(0), c.priorities().get(1), c.priorities().get(2))
                    .ackRequired(c.ackRequired()).recipients(c.recipients());
            case EventSpec.Forwarder f -> {
                LocalObject.Builder x = LocalObject.notificationForwarder(n, name).recipients(f.recipients());
                f.processId().ifPresent(x::processIdentifierFilter);
                yield f.localOnly() ? x.localEventsOnly() : x;
            }
            case EventSpec.EventLog l -> {
                LocalObject.Builder x = LocalObject.eventLog(n, name).bufferSize(l.buffer());
                if (l.stopWhenFull()) {
                    x.stopWhenFull();
                }
                yield l.localOnly() ? x.localEventsOnly() : x;
            }
            case EventSpec.Alerts a -> LocalObject.alertEnrollment(n, name).eventReporting(
                    LocalObject.EventReporting.alerts(a.notificationClass(), PRIORITY));
            case EventSpec.Watch w -> enrollment(d, p, w);
            case EventSpec.Alarm a -> throw new IllegalStateException(p.id() + " is a point");
        };
        p.description().ifPresent(b::description);
        return b;
    }

    private static LocalObject.Builder enrollment(Device d, Point p, EventSpec.Watch w) {
        long delay = w.reporting().delay().toSeconds();
        PropertyIdentifier property = PropertyIdentifier.PRESENT_VALUE;
        EventType type;
        EventParameter parameters;
        switch (w.rule()) {
            case EventSpec.Limits l when l.setpoint().isPresent() -> {
                type = EventType.FLOATING_LIMIT;
                parameters = new EventParameter.OfFloatingLimit(new FloatingLimitParameter(delay,
                        presentValue(l.setpoint().get()), l.low().orElse(Float.MAX_VALUE),
                        l.high().orElse(Float.MAX_VALUE), l.deadband()));
            }
            case EventSpec.Limits l -> {
                type = EventType.OUT_OF_RANGE;
                parameters = new EventParameter.OfOutOfRange(new OutOfRangeParameter(delay,
                        l.low().orElse(-Float.MAX_VALUE), l.high().orElse(Float.MAX_VALUE), l.deadband()));
            }
            case EventSpec.States s -> {
                type = EventType.CHANGE_OF_STATE;
                Point watched = d.object(w.object()).orElseThrow();
                parameters = new EventParameter.OfChangeOfState(new ChangeOfStateParameter(delay,
                        EventSpecReader.states(p, watched, s).stream().map(v -> watched.binary()
                                ? (PropertyStates) new PropertyStates.OfBinaryValue(number(v))
                                : new PropertyStates.OfUnsignedValue(number(v))).toList()));
            }
            case EventSpec.Feedback f -> {
                type = EventType.COMMAND_FAILURE;
                parameters = new EventParameter.OfCommandFailure(new CommandFailureParameter(delay,
                        presentValue(f.object())));
            }
            case EventSpec.Change c -> {
                type = EventType.CHANGE_OF_VALUE;
                parameters = new EventParameter.OfChangeOfValue(new ChangeOfValueParameter(delay,
                        new CovCriteria.OfReferencedPropertyIncrement(c.increment())));
            }
            case EventSpec.Flags f -> {
                type = EventType.CHANGE_OF_STATUS_FLAGS;
                property = PropertyIdentifier.STATUS_FLAGS;
                parameters = new EventParameter.OfChangeOfStatusFlags(new ChangeOfStatusFlagsParameter(delay,
                        f.flags()));
            }
            case EventSpec.Records r -> {
                type = EventType.BUFFER_READY;
                property = PropertyIdentifier.LOG_BUFFER;
                parameters = new EventParameter.OfBufferReady(new BufferReadyParameter(r.count(), 0));
            }
        }
        LocalObject.Builder b = LocalObject.eventEnrollment(p.id().instance(), p.name())
                .eventReporting(reporting(w.reporting(), type)).monitors(w.object(), property)
                .eventParameters(parameters);
        w.reporting().delayNormal().ifPresent(x -> b.timeDelayNormal(x.toSeconds()));
        return b;
    }

    private static DeviceObjectPropertyReference presentValue(ObjectIdentifier object) {
        return new DeviceObjectPropertyReference(object, PropertyIdentifier.PRESENT_VALUE, Optional.empty(),
                Optional.empty());
    }
}
