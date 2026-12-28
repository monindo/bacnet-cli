package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.DateTime;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Makes the Trend Log and Trend Log Multiple objects of a simulated device from a snapshot: they start empty, and the
 * simulation fills them.
 */
final class SnapshotLogs {

    /** The object types. */
    static final Set<ObjectType> TYPES = Set.of(ObjectType.TREND_LOG, ObjectType.TREND_LOG_MULTIPLE);

    /** The properties that the simulation keeps, or makes itself. */
    static final Set<String> PROPERTIES = Set.of("enable", "stop-when-full", "buffer-size", "log-buffer", "record-count",
            "total-record-count", "logging-type", "log-interval", "align-intervals", "interval-offset", "start-time",
            "stop-time", "trigger", "log-device-object-property", "client-cov-increment");

    private static final int POLLED = 0;
    private static final int COV = 1;
    private static final Duration SHORTEST = Duration.ofSeconds(1);
    private static final Duration LONGEST = Duration.ofDays(1);

    private SnapshotLogs() {
    }

    /**
     * A Trend Log or a Trend Log Multiple.
     *
     * @param o the object
     * @param name its name
     * @param device the device instance
     * @param issues receives what the simulation changes or leaves out
     * @return the builder
     * @throws IllegalArgumentException if a setting is not one that the server takes
     */
    static LocalObject.Builder object(Snapshot.Item o, String name, int device, List<String> issues) {
        boolean multiple = o.id().type().equals(ObjectType.TREND_LOG_MULTIPLE);
        LocalObject.Builder b = multiple ? LocalObject.trendLogMultiple(o.id().instance(), name)
                : LocalObject.trendLog(o.id().instance(), name);
        List<DeviceObjectPropertyReference> members = members(o, multiple);
        List<DeviceObjectPropertyReference> kept = members.stream().filter(m -> onDevice(m, device)).toList();
        if (kept.size() < members.size()) {
            int left = members.size() - kept.size();
            issues.add(left + (left == 1 ? " logged property" : " logged properties") + " left out: on another device");
        }
        unsigned(o, PropertyIdentifier.BUFFER_SIZE).filter(n -> n > 0).ifPresent(n -> {
            if (n > Limits.MAX_SERVE_LOG_BUFFER) {
                issues.add("buffer-size: " + Limits.MAX_SERVE_LOG_BUFFER + " in place of " + n);
            }
            b.bufferSize((int) Math.min(n, Limits.MAX_SERVE_LOG_BUFFER));
        });
        if (isTrue(o, PropertyIdentifier.STOP_WHEN_FULL)) {
            b.stopWhenFull();
        }
        if (o.value(PropertyIdentifier.ENABLE).filter(v -> v.equals(new BACnetValue.Bool(false))).isPresent()) {
            issues.add("enable: true in place of false");
        }
        if (kept.isEmpty()) {
            if (multiple) {
                interval(o, issues).ifPresent(b::logInterval);
            }
            return b; // a Trend Log without a logged property stays empty
        }
        if (multiple) {
            b.logMembers(kept);
        } else {
            b.logDeviceObjectProperty(kept.get(0));
        }
        long type = o.value(PropertyIdentifier.LOGGING_TYPE).filter(v -> v instanceof BACnetValue.Enumerated)
                .map(v -> ((BACnetValue.Enumerated) v).value()).orElse((long) POLLED);
        if (type == COV && !multiple) {
            o.value(PropertyIdentifier.CLIENT_COV_INCREMENT).filter(v -> v instanceof BACnetValue.Real)
                    .map(v -> ((BACnetValue.Real) v).value()).ifPresentOrElse(b::logChanges, b::logChanges);
        } else if (type == POLLED) {
            interval(o, issues).ifPresent(every -> {
                b.logInterval(every);
                if (isTrue(o, PropertyIdentifier.ALIGN_INTERVALS)) {
                    Duration offset = unsigned(o, PropertyIdentifier.INTERVAL_OFFSET).map(n -> Duration.ofMillis(
                            Math.min(n, LONGEST.toMillis()) * 10)).orElse(Duration.ZERO);
                    b.alignIntervals(Duration.ofMillis(offset.toMillis() % every.toMillis()));
                }
            });
        }
        b.logWindow(time(o, PropertyIdentifier.START_TIME).orElse(null),
                time(o, PropertyIdentifier.STOP_TIME).orElse(null));
        return b;
    }

    /** The simulation never reads another device: it can be the real one. */
    private static boolean onDevice(DeviceObjectPropertyReference m, int device) {
        return m.deviceIdentifier().filter(d -> d.instance() != device).isEmpty()
                && m.objectIdentifier().instance() != ObjectIdentifier.WILDCARD_INSTANCE;
    }

    private static List<DeviceObjectPropertyReference> members(Snapshot.Item o, boolean multiple) {
        PropertyIdentifier p = PropertyIdentifier.LOG_DEVICE_OBJECT_PROPERTY;
        return multiple ? decode(Datatypes.listOf(DeviceObjectPropertyReference.TYPE), o, p).orElse(List.of())
                : decode(DeviceObjectPropertyReference.TYPE, o, p).map(List::of).orElse(List.of());
    }

    /** The interval of a polled log, within the limits of the server; empty for 0. */
    private static Optional<Duration> interval(Snapshot.Item o, List<String> issues) {
        return unsigned(o, PropertyIdentifier.LOG_INTERVAL).filter(n -> n > 0).map(n -> {
            Duration every = n * 10 < SHORTEST.toMillis() ? SHORTEST
                    : n > LONGEST.toMillis() / 10 ? LONGEST : Duration.ofMillis(n * 10);
            if (every.toMillis() / 10 != n) {
                issues.add("log-interval: " + every.toSeconds() + " s in place of " + n / 100.0 + " s");
            }
            return every;
        });
    }

    private static Optional<LocalDateTime> time(Snapshot.Item o, PropertyIdentifier p) {
        return decode(DateTime.TYPE, o, p).flatMap(t -> Times.local(t.date(), t.time()));
    }

    private static boolean isTrue(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).filter(v -> v.equals(new BACnetValue.Bool(true))).isPresent();
    }

    private static Optional<Long> unsigned(Snapshot.Item o, PropertyIdentifier p) {
        return o.value(p).filter(v -> v instanceof BACnetValue.Unsigned).map(v -> ((BACnetValue.Unsigned) v).value())
                .filter(n -> n >= 0 && n <= 0xFFFF_FFFFL);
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
