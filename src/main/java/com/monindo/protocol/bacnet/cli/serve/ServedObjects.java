package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Makes the objects of the server from the configuration. The builder of the server checks each object (names,
 * ranges, units, values); a check that fails is a usage error at the place of the object in the file.
 */
final class ServedObjects {

    private ServedObjects() {
    }

    /**
     * The objects of one device.
     *
     * @param device the device
     * @return one object for each point, in the {@linkplain #ordered order} to add them
     * @throws CliException with {@link ExitCode#USAGE} for an object that the server refuses
     */
    static List<LocalObject> build(Device device) {
        List<LocalObject> objects = new ArrayList<>();
        for (Point p : ordered(device.objects())) {
            objects.add(build(device, p));
        }
        return objects;
    }

    /**
     * The objects that receive events first, then the points and the calendars in the order of the file, then the
     * enrollments and the schedules, which need the others.
     */
    static List<Point> ordered(List<Point> points) {
        return points.stream().sorted(Comparator.comparingInt(ServedObjects::rank)).toList();
    }

    private static int rank(Point p) {
        if (p.schedule().orElse(null) instanceof ScheduleSpec.Schedule) {
            return 2;
        }
        return switch (p.event().orElse(null)) {
            case EventSpec.Watch w -> 2;
            case null -> 1;
            case EventSpec.Alarm a -> 1;
            default -> 0;
        };
    }

    /**
     * The object of one point.
     *
     * @param device the device of the point
     * @param p the point
     * @return the object
     * @throws CliException with {@link ExitCode#USAGE} for an object that the server refuses
     */
    static LocalObject build(Device device, Point p) {
        try {
            return (p.schedule().isPresent() ? ScheduleSpecReader.builder(p)
                    : p.event().isPresent() && !p.hasValue() ? EventObjects.builder(device, p) : builder(device, p))
                    .build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + Text.oneLine(e.getMessage()));
        }
    }

    private static LocalObject.Builder builder(Device device, Point p) {
        int n = p.id().instance();
        String name = p.name();
        ObjectType t = p.id().type();
        LocalObject.Builder b;
        if (t.equals(ObjectType.ANALOG_INPUT)) {
            b = LocalObject.analogInput(n, name);
        } else if (t.equals(ObjectType.ANALOG_OUTPUT)) {
            b = LocalObject.analogOutput(n, name);
        } else if (t.equals(ObjectType.ANALOG_VALUE)) {
            b = LocalObject.analogValue(n, name);
        } else if (t.equals(ObjectType.BINARY_INPUT)) {
            b = LocalObject.binaryInput(n, name);
        } else if (t.equals(ObjectType.BINARY_OUTPUT)) {
            b = LocalObject.binaryOutput(n, name);
        } else if (t.equals(ObjectType.BINARY_VALUE)) {
            b = LocalObject.binaryValue(n, name);
        } else if (t.equals(ObjectType.MULTI_STATE_INPUT)) {
            b = LocalObject.multiStateInput(n, name, p.states().size());
        } else if (t.equals(ObjectType.MULTI_STATE_OUTPUT)) {
            b = LocalObject.multiStateOutput(n, name, p.states().size());
        } else if (t.equals(ObjectType.MULTI_STATE_VALUE)) {
            b = LocalObject.multiStateValue(n, name, p.states().size());
        } else if (p.file()) {
            return file(p);
        } else if (t.equals(ObjectType.TREND_LOG)) {
            b = LocalObject.trendLog(n, name);
        } else {
            b = LocalObject.trendLogMultiple(n, name);
        }
        p.description().ifPresent(b::description);
        if (p.trendLog()) {
            ServeConfig.Log log = p.log().orElseThrow();
            if (t.equals(ObjectType.TREND_LOG)) {
                b.logDeviceObjectProperty(log.objects().get(0), PropertyIdentifier.PRESENT_VALUE);
            } else {
                log.objects().forEach(o -> b.logMember(o, PropertyIdentifier.PRESENT_VALUE));
            }
            switch (log.when()) {
                case ServeConfig.Every e -> b.logInterval(e.every());
                case ServeConfig.OnChange c -> c.increment().ifPresentOrElse(b::logChanges, b::logChanges);
            }
            return b.bufferSize(log.buffer());
        }
        p.units().ifPresent(b::units);
        p.covIncrement().ifPresent(b::covIncrement);
        if (p.min().isPresent()) {
            b.range(p.min().get(), p.max().orElseThrow());
        }
        if (p.activeText().isPresent()) {
            b.texts(p.activeText().get(), p.inactiveText().orElseThrow());
        }
        if (p.multiState()) {
            b.stateText(p.states());
        }
        boolean value = p.id().type().equals(ObjectType.ANALOG_VALUE)
                || p.id().type().equals(ObjectType.BINARY_VALUE) || p.id().type().equals(ObjectType.MULTI_STATE_VALUE);
        if (value && (p.writable() || ScheduleSpecReader.isTarget(device, p.id()))) {
            b.commandable();
        }
        first(device, p).ifPresent(b::presentValue);
        if (p.event().orElse(null) instanceof EventSpec.Alarm a) {
            EventObjects.alarm(b, p, a);
        }
        return b;
    }

    private static LocalObject.Builder file(Point p) {
        ServeConfig.Content c = p.content().orElseThrow();
        LocalObject.Builder b = LocalObject.file(p.id().instance(), p.name()).content(content(p))
                .maxFileSize(c.maxSize());
        p.description().ifPresent(b::description);
        c.type().ifPresent(b::fileType);
        if (!p.writable()) {
            b.readOnly();
        }
        return b;
    }

    /**
     * The content of a File object, read from its file now.
     *
     * @param p the point of a File object
     * @return the bytes; none without a {@code path}
     * @throws CliException with {@link ExitCode#USAGE} if the file cannot be read or is larger than {@code max-size}
     */
    static byte[] content(Point p) {
        ServeConfig.Content c = p.content().orElseThrow();
        if (c.path().isEmpty()) {
            return new byte[0];
        }
        Path path = c.path().get();
        try {
            if (!Files.isRegularFile(path)) { // a pipe would never end, a device could never answer
                throw new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + path
                        + (Files.exists(path) ? " is not a regular file" : " does not exist"));
            }
            try (InputStream in = Files.newInputStream(path)) {
                byte[] bytes = in.readNBytes(c.maxSize() + 1);
                if (bytes.length > c.maxSize()) {
                    throw new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + path + " is larger than "
                            + c.maxSize() + " bytes ('max-size')");
                }
                return bytes;
            }
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + path + " cannot be read: "
                    + SecureFiles.reason(e));
        }
    }

    /**
     * The first Present_Value: {@code value}, or the value of a {@code static} source; for an object with an alarm, a
     * value that is no alarm; for an analog object with a range that leaves out 0, the minimum.
     */
    static Optional<BACnetValue> first(Device device, Point p) {
        Optional<BACnetValue> v = p.value().or(() -> p.source().filter(ServeConfig.Static.class::isInstance)
                .map(s -> ((ServeConfig.Static) s).value())).or(() -> EventObjects.quiet(device, p));
        if (v.isEmpty() && p.min().isPresent() && (p.min().get() > 0 || p.max().orElseThrow() < 0)) {
            v = Optional.of(new BACnetValue.Real(p.min().get()));
        }
        return v;
    }
}
