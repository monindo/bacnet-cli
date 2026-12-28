package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.EventParameter;
import com.monindo.protocol.bacnet.type.FaultParameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Makes the event part of a simulated device from a snapshot: the alarms of the points, and the event objects. */
final class SnapshotEvents {

    /** The object types that exist for events. */
    static final Set<ObjectType> TYPES = Set.of(ObjectType.NOTIFICATION_CLASS, ObjectType.EVENT_ENROLLMENT,
            ObjectType.ALERT_ENROLLMENT, ObjectType.EVENT_LOG, ObjectType.NOTIFICATION_FORWARDER);

    /** What each event source has. */
    private static final Set<String> SOURCE = Set.of("notification-class", "event-enable", "notify-type",
            "acked-transitions", "event-time-stamps", "event-detection-enable");
    /** The properties of an alarm of a point. */
    private static final Set<String> POINT = Set.of("time-delay", "time-delay-normal", "high-limit", "low-limit",
            "deadband", "limit-enable", "alarm-value", "alarm-values", "fault-values", "feedback-value");
    private static final Set<String> OBJECTS = Set.of("priority", "ack-required", "recipient-list", "event-type",
            "event-parameters", "object-property-reference", "fault-type", "fault-parameters", "time-delay-normal",
            "buffer-size", "stop-when-full", "enable", "record-count", "total-record-count", "log-buffer",
            "subscribed-recipients", "process-identifier-filter", "local-forwarding-only");

    private static final Datatype<List<Destination>> DESTINATIONS = Datatypes.listOf(Destination.TYPE);
    /** The priority of an object whose class is not in the device. */
    private static final int PRIORITY = 127;

    private SnapshotEvents() {
    }

    /** Whether the simulation keeps this property of an event object. */
    static boolean kept(String property) {
        return SOURCE.contains(property) || OBJECTS.contains(property);
    }

    /** Whether the simulation keeps this property of a point that has an alarm. */
    static boolean keptOfAlarm(String property) {
        return SOURCE.contains(property) || POINT.contains(property);
    }

    /**
     * Adds the alarm of a point.
     *
     * @param b the builder of the point
     * @param o the point
     * @param issues receives what the simulation changes
     * @return whether the point has an alarm that the simulation keeps
     * @throws IllegalArgumentException if a setting is not one that the server takes
     */
    static boolean alarm(LocalObject.Builder b, Snapshot.Item o, List<String> issues) {
        Optional<Long> nc = number(o, PropertyIdentifier.NOTIFICATION_CLASS);
        if (nc.isEmpty() || o.value(PropertyIdentifier.EVENT_DETECTION_ENABLE)
                .filter(v -> v.equals(new BACnetValue.Bool(false))).isPresent()) {
            return false;
        }
        ObjectType t = o.id().type();
        long delay = number(o, PropertyIdentifier.TIME_DELAY).orElse(0L);
        EventType type;
        if (t.equals(ObjectType.ANALOG_INPUT) || t.equals(ObjectType.ANALOG_OUTPUT)
                || t.equals(ObjectType.ANALOG_VALUE)) {
            Optional<Float> high = real(o, PropertyIdentifier.HIGH_LIMIT);
            Optional<Float> low = real(o, PropertyIdentifier.LOW_LIMIT);
            if (high.isEmpty() || low.isEmpty()) {
                return false;
            }
            BACnetValue.BitString on = bits(o, PropertyIdentifier.LIMIT_ENABLE);
            b.outOfRange(new LocalObject.OutOfRange(high.get(), low.get(),
                    real(o, PropertyIdentifier.DEADBAND).orElse(0f), on == null || on.length() > 1 && on.get(1),
                    on == null || on.length() > 0 && on.get(0), delay));
            type = EventType.OUT_OF_RANGE;
        } else if (t.equals(ObjectType.BINARY_OUTPUT) || t.equals(ObjectType.MULTI_STATE_OUTPUT)) {
            if (delay == 0) {
                issues.add("time-delay: 1 s in place of 0: the simulated equipment follows a command after it");
            }
            b.commandFailure(Math.max(1, delay));
            type = EventType.COMMAND_FAILURE;
        } else {
            Optional<Long> one = number(o, PropertyIdentifier.ALARM_VALUE);
            List<Integer> alarm = one.map(v -> List.of(v.intValue())).orElseGet(
                    () -> numbers(o, PropertyIdentifier.ALARM_VALUES));
            List<Integer> fault = numbers(o, PropertyIdentifier.FAULT_VALUES);
            if (alarm.isEmpty() && fault.isEmpty()) {
                return false;
            }
            b.changeOfState(new LocalObject.ChangeOfState(alarm, fault, delay));
            type = EventType.CHANGE_OF_STATE;
        }
        number(o, PropertyIdentifier.TIME_DELAY_NORMAL).ifPresent(b::timeDelayNormal);
        b.eventReporting(reporting(o, nc.get(), type));
        return true;
    }

    private static LocalObject.EventReporting reporting(Snapshot.Item o, long nc, EventType type) {
        BACnetValue.BitString enable = bits(o, PropertyIdentifier.EVENT_ENABLE);
        return new LocalObject.EventReporting(nc, NotifyType.of(number(o, PropertyIdentifier.NOTIFY_TYPE).orElse(0L)),
                type, enable == null ? EventTransitions.ALL : EventTransitions.of(enable), EventTransitions.NONE,
                PRIORITY, PRIORITY, PRIORITY);
    }

    /**
     * An event object.
     *
     * @param o the object
     * @param name its name
     * @param alarms who gets the notifications
     * @param issues receives what the simulation leaves out
     * @return the builder
     * @throws IllegalArgumentException if a setting is missing, or is not one that the server takes
     */
    static LocalObject.Builder object(Snapshot.Item o, String name, SimAlarms alarms, List<String> issues) {
        int n = o.id().instance();
        ObjectType t = o.id().type();
        if (t.equals(ObjectType.NOTIFICATION_CLASS)) {
            if (number(o, PropertyIdentifier.NOTIFICATION_CLASS).filter(c -> c != n).isPresent()) {
                throw new IllegalArgumentException("its Notification_Class is not its instance");
            }
            LocalObject.Builder b = LocalObject.notificationClass(n, name).recipients(recipients(o, alarms, issues));
            List<Integer> p = numbers(o, PropertyIdentifier.PRIORITY);
            if (p.size() == 3) {
                b.priorities(p.get(0), p.get(1), p.get(2));
            }
            BACnetValue.BitString ack = bits(o, PropertyIdentifier.ACK_REQUIRED);
            return ack == null ? b : b.ackRequired(EventTransitions.of(ack));
        }
        if (t.equals(ObjectType.EVENT_LOG)) {
            LocalObject.Builder b = LocalObject.eventLog(n, name);
            number(o, PropertyIdentifier.BUFFER_SIZE).ifPresent(s -> b.bufferSize(Math.clamp(s,
                    LocalObject.MIN_EVENT_LOG_BUFFER_SIZE, LocalObject.DEFAULT_BUFFER_SIZE)));
            if (o.value(PropertyIdentifier.STOP_WHEN_FULL).filter(new BACnetValue.Bool(true)::equals).isPresent()) {
                b.stopWhenFull();
            }
            return alarms.acceptEvents() ? b : b.localEventsOnly();
        }
        if (t.equals(ObjectType.NOTIFICATION_FORWARDER)) {
            LocalObject.Builder b = LocalObject.notificationForwarder(n, name).recipients(recipients(o, alarms, issues));
            number(o, PropertyIdentifier.PROCESS_IDENTIFIER_FILTER).ifPresent(b::processIdentifierFilter);
            boolean local = o.value(PropertyIdentifier.LOCAL_FORWARDING_ONLY).filter(new BACnetValue.Bool(true)::equals)
                    .isPresent();
            return alarms.acceptEvents() && !local ? b : b.localEventsOnly();
        }
        long nc = number(o, PropertyIdentifier.NOTIFICATION_CLASS).orElseThrow(
                () -> new IllegalArgumentException("it has no Notification_Class"));
        if (t.equals(ObjectType.ALERT_ENROLLMENT)) {
            return LocalObject.alertEnrollment(n, name).eventReporting(LocalObject.EventReporting.alerts(nc, PRIORITY));
        }
        DeviceObjectPropertyReference watched = decode(DeviceObjectPropertyReference.TYPE, o,
                PropertyIdentifier.OBJECT_PROPERTY_REFERENCE);
        LocalObject.Builder b = LocalObject.eventEnrollment(n, name)
                .monitors(watched.objectIdentifier(), watched.propertyIdentifier())
                .eventParameters(decode(EventParameter.TYPE, o, PropertyIdentifier.EVENT_PARAMETERS))
                .eventReporting(reporting(o, nc, EventType.of(number(o, PropertyIdentifier.EVENT_TYPE).orElseThrow(
                        () -> new IllegalArgumentException("it has no Event_Type")))));
        number(o, PropertyIdentifier.TIME_DELAY_NORMAL).ifPresent(b::timeDelayNormal);
        if (number(o, PropertyIdentifier.FAULT_TYPE).filter(f -> f != 0).isPresent()) {
            b.faultParameters(decode(FaultParameter.TYPE, o, PropertyIdentifier.FAULT_PARAMETERS));
        }
        return b;
    }

    /**
     * The device and the object that an Event Enrollment watches, to leave it out when the simulation does not have
     * them.
     */
    static Optional<String> notWatched(Snapshot.Item o, int device, Set<ObjectIdentifier> present) {
        DeviceObjectPropertyReference r = decode(DeviceObjectPropertyReference.TYPE, o,
                PropertyIdentifier.OBJECT_PROPERTY_REFERENCE);
        if (r.deviceIdentifier().isPresent() && r.deviceIdentifier().get().instance() != device) {
            return Optional.of("it watches another device");
        }
        return present.contains(r.objectIdentifier()) ? Optional.empty()
                : Optional.of("it watches " + Values.object(r.objectIdentifier()) + ", which is not simulated");
    }

    /** The recipients of the object: those of the options, and those of the snapshot when they stay. */
    private static List<Destination> recipients(Snapshot.Item o, SimAlarms alarms, List<String> issues) {
        List<Destination> out = new ArrayList<>(o.id().type().equals(ObjectType.NOTIFICATION_CLASS)
                ? alarms.destinations() : List.of());
        if (o.value(PropertyIdentifier.RECIPIENT_LIST).isEmpty()) {
            return out;
        }
        List<Destination> before = decode(DESTINATIONS, o, PropertyIdentifier.RECIPIENT_LIST);
        int left = 0;
        for (Destination d : before) {
            if (alarms.keepRecipients() && !Recipients.isBroadcast(d.recipient())) {
                out.add(d);
            } else {
                left++;
            }
        }
        if (left > 0) {
            issues.add(left + (left == 1 ? " recipient" : " recipients") + " left out"
                    + (alarms.keepRecipients() ? ": a broadcast" : ""));
        }
        return out;
    }

    private static <T> T decode(Datatype<T> type, Snapshot.Item o, PropertyIdentifier p) {
        BACnetValue v = o.value(p).orElseThrow(() -> new IllegalArgumentException("it has no " + p.name()));
        try {
            return type.decode(v);
        } catch (BACnetProtocolException e) {
            throw new IllegalArgumentException(p.name() + " cannot be read: " + e.getMessage(), e);
        }
    }

    private static Optional<Long> number(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).flatMap(SnapshotEvents::number);
    }

    private static Optional<Long> number(BACnetValue v) {
        return switch (v) {
            case BACnetValue.Unsigned u -> Optional.of(u.value());
            case BACnetValue.Enumerated e -> Optional.of(e.value());
            default -> Optional.empty();
        };
    }

    private static List<Integer> numbers(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).map(Values::elements).orElse(List.of()).stream().map(SnapshotEvents::number)
                .flatMap(Optional::stream).filter(n -> n <= Integer.MAX_VALUE).map(Long::intValue).toList();
    }

    private static Optional<Float> real(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).filter(BACnetValue.Real.class::isInstance).map(v -> ((BACnetValue.Real) v).value());
    }

    private static BACnetValue.BitString bits(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).orElse(null) instanceof BACnetValue.BitString b ? b : null;
    }
}
