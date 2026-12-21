package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Makes the objects of a simulated device from a snapshot: each analog, binary and multi-state object with the
 * properties that the server publishes. What it cannot keep becomes an issue line.
 */
public final class SnapshotObjects {

    /** The object types that a snapshot simulation keeps. */
    static final Set<ObjectType> TYPES = Set.of(ObjectType.ANALOG_INPUT, ObjectType.ANALOG_OUTPUT,
            ObjectType.ANALOG_VALUE, ObjectType.BINARY_INPUT, ObjectType.BINARY_OUTPUT, ObjectType.BINARY_VALUE,
            ObjectType.MULTI_STATE_INPUT, ObjectType.MULTI_STATE_OUTPUT, ObjectType.MULTI_STATE_VALUE);

    /** The properties that the server makes itself, or that the simulation keeps: not an issue. */
    static final Set<String> KEPT = Set.of("object-identifier", "object-name", "object-type", "property-list",
            "status-flags", "event-state", "reliability", "out-of-service", "priority-array",
            "current-command-priority", "number-of-states", "description", "units", "present-value",
            "relinquish-default", "cov-increment", "min-pres-value", "max-pres-value", "inactive-text",
            "active-text", "state-text", "polarity");

    /** The most issue lines for one device; more are counted in one line. */
    static final int MAX_ISSUES = 200;

    private SnapshotObjects() {
    }

    /**
     * The device to simulate.
     *
     * @param d the device of the snapshot
     * @return the device, with its objects and its issues
     */
    public static SimDevice device(Snapshot.Device d) {
        ObjectIdentifier self = new ObjectIdentifier(ObjectType.DEVICE, d.instance());
        Optional<Snapshot.Item> device = d.object(self);
        Optional<String> name = device.flatMap(o -> text(o, PropertyIdentifier.OBJECT_NAME));
        Optional<String> description = device.flatMap(o -> text(o, PropertyIdentifier.DESCRIPTION));
        List<LocalObject> objects = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        int more = 0;
        if (d.error().isPresent()) {
            issues.add("device " + d.instance() + ": the snapshot has no objects: " + Text.oneLine(d.error().get()));
        }
        for (Snapshot.Item o : d.objects()) {
            if (o.id().type().equals(ObjectType.DEVICE)) {
                continue;
            }
            List<String> found = new ArrayList<>();
            object(d.instance(), o, found).ifPresent(objects::add);
            for (String issue : found) {
                if (issues.size() < MAX_ISSUES) {
                    issues.add(issue);
                } else {
                    more++;
                }
            }
        }
        if (more > 0) {
            issues.add("device " + d.instance() + ": " + more + " more issues, not shown");
        }
        return new SimDevice(d.instance(), name, description, SimSettings.SNAPSHOT_MODEL_NAME, objects, issues);
    }

    private static Optional<LocalObject> object(int device, Snapshot.Item o, List<String> issues) {
        String at = "device " + device + " " + Values.object(o.id());
        ObjectType type = o.id().type();
        if (!TYPES.contains(type)) {
            issues.add(at + ": the object type is not simulated");
            return Optional.empty();
        }
        String name = text(o, PropertyIdentifier.OBJECT_NAME).filter(n -> !n.isEmpty()).orElse(Values.object(o.id()));
        List<String> states = o.value(PropertyIdentifier.STATE_TEXT).map(SnapshotObjects::texts).orElse(List.of());
        int count = o.value(PropertyIdentifier.NUMBER_OF_STATES).filter(v -> v instanceof BACnetValue.Unsigned)
                .map(v -> (int) Math.min(Integer.MAX_VALUE, ((BACnetValue.Unsigned) v).value()))
                .orElse(Math.max(states.size(), 2));
        LocalObject.Builder b;
        try {
            b = factory(o.id(), name, count);
        } catch (IllegalArgumentException e) {
            issues.add(at + ": refused: " + Text.oneLine(e.getMessage()));
            return Optional.empty();
        }
        apply(issues, at, "description", () -> text(o, PropertyIdentifier.DESCRIPTION).ifPresent(b::description));
        apply(issues, at, "units", () -> o.value(PropertyIdentifier.UNITS).filter(v -> v instanceof
                BACnetValue.Enumerated e && e.value() <= Integer.MAX_VALUE)
                .ifPresent(v -> b.units((int) ((BACnetValue.Enumerated) v).value())));
        apply(issues, at, "cov-increment", () -> real(o, PropertyIdentifier.COV_INCREMENT).ifPresent(b::covIncrement));
        Optional<Float> min = real(o, PropertyIdentifier.MIN_PRES_VALUE);
        Optional<Float> max = real(o, PropertyIdentifier.MAX_PRES_VALUE);
        if (min.isPresent() && max.isPresent()) {
            apply(issues, at, "min-pres-value and max-pres-value", () -> b.range(min.get(), max.get()));
        }
        Optional<String> active = text(o, PropertyIdentifier.ACTIVE_TEXT);
        Optional<String> inactive = text(o, PropertyIdentifier.INACTIVE_TEXT);
        if (active.isPresent() && inactive.isPresent()) {
            apply(issues, at, "active-text and inactive-text", () -> b.texts(active.get(), inactive.get()));
        }
        if (!states.isEmpty()) {
            apply(issues, at, "state-text", () -> b.stateText(states));
        }
        if (o.value(PropertyIdentifier.POLARITY).filter(v -> v instanceof BACnetValue.Enumerated e
                && e.value() == 1).isPresent()) {
            apply(issues, at, "polarity", b::reversePolarity);
        }
        boolean value = type.equals(ObjectType.ANALOG_VALUE) || type.equals(ObjectType.BINARY_VALUE)
                || type.equals(ObjectType.MULTI_STATE_VALUE);
        if (value && o.value(PropertyIdentifier.PRIORITY_ARRAY).isPresent()) {
            apply(issues, at, "priority-array", b::commandable);
        }
        o.value(PropertyIdentifier.RELINQUISH_DEFAULT).ifPresent(v -> apply(issues, at, "relinquish-default",
                () -> b.relinquishDefault(v)));
        o.value(PropertyIdentifier.PRESENT_VALUE).ifPresent(v -> apply(issues, at, "present-value",
                () -> b.presentValue(v)));
        List<String> left = new ArrayList<>();
        for (Map.Entry<String, BACnetValue> e : o.values().entrySet()) {
            if (KEPT.contains(e.getKey())) {
                continue;
            }
            PropertyIdentifier p = PropertyNames.parse(e.getKey());
            if (p.value() >= LocalObject.FIRST_PROPRIETARY_PROPERTY) {
                apply(issues, at, e.getKey(), () -> b.property(p, e.getValue()));
            } else {
                left.add(e.getKey());
            }
        }
        if (!left.isEmpty()) {
            issues.add(at + ": not simulated: " + Text.oneLine(String.join(", ", left)));
        }
        try {
            return Optional.of(b.build());
        } catch (IllegalArgumentException | IllegalStateException e) {
            issues.add(at + ": refused: " + Text.oneLine(e.getMessage()));
            return Optional.empty();
        }
    }

    private static LocalObject.Builder factory(ObjectIdentifier id, String name, int states) {
        int i = id.instance();
        ObjectType t = id.type();
        if (t.equals(ObjectType.ANALOG_INPUT)) {
            return LocalObject.analogInput(i, name);
        } else if (t.equals(ObjectType.ANALOG_OUTPUT)) {
            return LocalObject.analogOutput(i, name);
        } else if (t.equals(ObjectType.ANALOG_VALUE)) {
            return LocalObject.analogValue(i, name);
        } else if (t.equals(ObjectType.BINARY_INPUT)) {
            return LocalObject.binaryInput(i, name);
        } else if (t.equals(ObjectType.BINARY_OUTPUT)) {
            return LocalObject.binaryOutput(i, name);
        } else if (t.equals(ObjectType.BINARY_VALUE)) {
            return LocalObject.binaryValue(i, name);
        } else if (t.equals(ObjectType.MULTI_STATE_INPUT)) {
            return LocalObject.multiStateInput(i, name, states);
        } else if (t.equals(ObjectType.MULTI_STATE_OUTPUT)) {
            return LocalObject.multiStateOutput(i, name, states);
        }
        return LocalObject.multiStateValue(i, name, states);
    }

    private static void apply(List<String> issues, String at, String what, Runnable r) {
        try {
            r.run();
        } catch (IllegalArgumentException | IllegalStateException e) {
            issues.add(at + ": " + what + " refused: " + Text.oneLine(e.getMessage()));
        }
    }

    private static Optional<String> text(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).filter(v -> v instanceof BACnetValue.CharacterString)
                .map(v -> ((BACnetValue.CharacterString) v).text());
    }

    private static Optional<Float> real(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).filter(v -> v instanceof BACnetValue.Real).map(v -> ((BACnetValue.Real) v).value());
    }

    private static List<String> texts(BACnetValue v) {
        List<BACnetValue> items = Values.elements(v);
        if (items.stream().allMatch(s -> s instanceof BACnetValue.CharacterString)) {
            return items.stream().map(s -> ((BACnetValue.CharacterString) s).text()).toList();
        }
        return List.of();
    }
}
