package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DateRange;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Makes the Schedule and Calendar objects of a simulated device from a snapshot: the simulation executes them. */
final class SnapshotSchedules {

    /** The object types. */
    static final Set<ObjectType> TYPES = Set.of(ObjectType.SCHEDULE, ObjectType.CALENDAR);

    /** The properties that the simulation keeps. */
    static final Set<String> PROPERTIES = Set.of("date-list", "weekly-schedule", "exception-schedule",
            "schedule-default", "effective-period", "list-of-object-property-references", "priority-for-writing",
            "write-every-scheduled-action");

    private SnapshotSchedules() {
    }

    /** The objects of the device that its schedules write; a list that does not decode gives none. */
    static Set<ObjectIdentifier> targets(Snapshot.Device d) {
        Set<ObjectIdentifier> out = new HashSet<>();
        for (Snapshot.Item o : d.objects()) {
            if (o.id().type().equals(ObjectType.SCHEDULE)) {
                try {
                    decode(Datatypes.listOf(DeviceObjectPropertyReference.TYPE), o,
                            PropertyIdentifier.LIST_OF_OBJECT_PROPERTY_REFERENCES).orElse(List.of())
                            .forEach(r -> out.add(r.objectIdentifier()));
                } catch (IllegalArgumentException e) {
                    // The schedule itself is refused, with an issue line.
                }
            }
        }
        return out;
    }

    /**
     * A Schedule or a Calendar.
     *
     * @param o the object
     * @param name its name
     * @param device the device instance
     * @param issues receives what the simulation leaves out
     * @return the builder
     * @throws IllegalArgumentException if a setting is not one that the server takes
     */
    static LocalObject.Builder object(Snapshot.Item o, String name, int device, List<String> issues) {
        int n = o.id().instance();
        if (o.id().type().equals(ObjectType.CALENDAR)) {
            LocalObject.Builder b = LocalObject.calendar(n, name);
            decode(Datatypes.listOf(CalendarEntry.TYPE), o, PropertyIdentifier.DATE_LIST).ifPresent(b::dateList);
            return b;
        }
        LocalObject.Builder b = LocalObject.schedule(n, name).highestPriorityForWriting(Priority.of(1));
        o.value(PropertyIdentifier.SCHEDULE_DEFAULT).ifPresent(b::scheduleDefault);
        decode(Datatypes.listOf(DailySchedule.TYPE), o, PropertyIdentifier.WEEKLY_SCHEDULE)
                .filter(w -> !w.isEmpty()).ifPresent(b::weeklySchedule);
        decode(Datatypes.listOf(SpecialEvent.TYPE), o, PropertyIdentifier.EXCEPTION_SCHEDULE)
                .ifPresent(b::exceptionSchedule);
        decode(DateRange.TYPE, o, PropertyIdentifier.EFFECTIVE_PERIOD).ifPresent(b::effectivePeriod);
        o.value(PropertyIdentifier.PRIORITY_FOR_WRITING).ifPresent(v -> {
            if (!(v instanceof BACnetValue.Unsigned u) || u.value() < 1 || u.value() > 16) {
                throw new IllegalArgumentException("its Priority_For_Writing is not 1 to 16");
            }
            b.priorityForWriting(Priority.of((int) u.value()));
        });
        o.value(PropertyIdentifier.WRITE_EVERY_SCHEDULED_ACTION).filter(v -> v instanceof BACnetValue.Bool)
                .ifPresent(v -> b.writeEveryScheduledAction(((BACnetValue.Bool) v).value()));
        List<DeviceObjectPropertyReference> kept = new ArrayList<>();
        int left = 0;
        ObjectIdentifier self = new ObjectIdentifier(ObjectType.DEVICE, device);
        for (DeviceObjectPropertyReference r : decode(Datatypes.listOf(DeviceObjectPropertyReference.TYPE), o,
                PropertyIdentifier.LIST_OF_OBJECT_PROPERTY_REFERENCES).orElse(List.of())) {
            // The simulation never writes another device: it can be the real one.
            if (r.deviceIdentifier().filter(d -> !d.equals(self)).isPresent()
                    || r.objectIdentifier().type().equals(ObjectType.SCHEDULE)) {
                left++;
            } else {
                kept.add(r);
            }
        }
        if (left > 0) {
            issues.add(left + (left == 1 ? " target" : " targets") + " left out: on another device, or a Schedule");
        }
        return b.scheduleTargets(kept);
    }

    private static <T> Optional<T> decode(Datatype<T> type, Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).map(v -> {
            try {
                return type.decode(v);
            } catch (BACnetProtocolException e) {
                throw new IllegalArgumentException(p.name() + " cannot be read: " + e.getMessage(), e);
            }
        });
    }
}
