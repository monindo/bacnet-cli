package com.monindo.protocol.bacnet.cli.snapshot;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The difference of two snapshots: devices, objects and properties added, removed or changed. */
public final class SnapshotDiff {

    /** The properties that every diff leaves out: they change by themselves. */
    public static final List<String> ALWAYS_IGNORED = List.of("local-date", "local-time");

    private SnapshotDiff() {
    }

    /** What happened to a device, an object or a property. */
    public enum Status {
        /** Only in the second snapshot. */
        ADDED,
        /** Only in the first snapshot. */
        REMOVED,
        /** In both, with differences. */
        CHANGED;

        @Override
        public String toString() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * A property that differs.
     *
     * @param property the property name
     * @param before its value in the first snapshot, if it had one
     * @param after its value in the second snapshot, if it has one
     */
    public record Property(String property, Optional<BACnetValue> before, Optional<BACnetValue> after) {
    }

    /**
     * An object that differs.
     *
     * @param id the object
     * @param status added, removed or changed
     * @param properties the properties that differ, when changed
     */
    public record Item(ObjectIdentifier id, Status status, List<Property> properties) {

        /** Keeps a copy of the list. */
        public Item {
            properties = List.copyOf(properties);
        }
    }

    /**
     * A device that differs.
     *
     * @param instance the device
     * @param status added, removed or changed
     * @param objects the objects that differ, when changed
     */
    public record Device(int instance, Status status, List<Item> objects) {

        /** Keeps a copy of the list. */
        public Device {
            objects = List.copyOf(objects);
        }
    }

    /**
     * Compares two snapshots.
     *
     * @param a the first snapshot
     * @param b the second snapshot
     * @param ignored the property names to leave out, with {@link #ALWAYS_IGNORED}
     * @return the devices that differ, in the order of {@code a}, then the devices only in {@code b}
     */
    public static List<Device> compare(Snapshot a, Snapshot b, Set<String> ignored) {
        Set<String> skip = new LinkedHashSet<>(ALWAYS_IGNORED);
        skip.addAll(ignored);
        List<Device> out = new ArrayList<>();
        for (Snapshot.Device da : a.devices()) {
            Optional<Snapshot.Device> db = b.devices().stream().filter(d -> d.instance() == da.instance()).findFirst();
            if (db.isEmpty()) {
                out.add(new Device(da.instance(), Status.REMOVED, List.of()));
                continue;
            }
            List<Item> items = new ArrayList<>();
            for (Snapshot.Item oa : da.objects()) {
                Optional<Snapshot.Item> ob = db.get().object(oa.id());
                if (ob.isEmpty()) {
                    items.add(new Item(oa.id(), Status.REMOVED, List.of()));
                    continue;
                }
                List<Property> props = properties(oa.values(), ob.get().values(), skip);
                if (!props.isEmpty()) {
                    items.add(new Item(oa.id(), Status.CHANGED, props));
                }
            }
            for (Snapshot.Item ob : db.get().objects()) {
                if (da.object(ob.id()).isEmpty()) {
                    items.add(new Item(ob.id(), Status.ADDED, List.of()));
                }
            }
            if (!items.isEmpty()) {
                out.add(new Device(da.instance(), Status.CHANGED, items));
            }
        }
        for (Snapshot.Device db : b.devices()) {
            if (a.devices().stream().noneMatch(d -> d.instance() == db.instance())) {
                out.add(new Device(db.instance(), Status.ADDED, List.of()));
            }
        }
        return out;
    }

    private static List<Property> properties(Map<String, BACnetValue> a, Map<String, BACnetValue> b,
            Set<String> skip) {
        List<Property> out = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>(a.keySet());
        names.addAll(b.keySet());
        for (String n : names) {
            if (skip.contains(n)) {
                continue;
            }
            Optional<BACnetValue> va = Optional.ofNullable(a.get(n));
            Optional<BACnetValue> vb = Optional.ofNullable(b.get(n));
            if (!va.equals(vb)) {
                out.add(new Property(n, va, vb));
            }
        }
        return out;
    }
}
