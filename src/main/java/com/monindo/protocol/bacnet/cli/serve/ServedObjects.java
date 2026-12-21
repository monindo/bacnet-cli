package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.util.ArrayList;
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
     * @return one object for each point, in the order of the file
     * @throws CliException with {@link ExitCode#USAGE} for an object that the server refuses
     */
    static List<LocalObject> build(Device device) {
        List<LocalObject> objects = new ArrayList<>();
        for (Point p : device.objects()) {
            objects.add(build(p));
        }
        return objects;
    }

    /**
     * The object of one point.
     *
     * @param p the point
     * @return the object
     * @throws CliException with {@link ExitCode#USAGE} for an object that the server refuses
     */
    static LocalObject build(Point p) {
        try {
            return builder(p).build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + Text.oneLine(e.getMessage()));
        }
    }

    private static LocalObject.Builder builder(Point p) {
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
        } else {
            b = LocalObject.trendLog(n, name);
        }
        p.description().ifPresent(b::description);
        if (p.trendLog()) {
            ServeConfig.Log log = p.log().orElseThrow();
            return b.logDeviceObjectProperty(log.object(), PropertyIdentifier.PRESENT_VALUE).logInterval(log.every())
                    .bufferSize(log.buffer());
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
        if (p.writable() && value) {
            b.commandable();
        }
        first(p).ifPresent(b::presentValue);
        return b;
    }

    /**
     * The first Present_Value: {@code value}, or the value of a {@code static} source; for an analog object with a
     * range that leaves out 0, the minimum.
     */
    static Optional<BACnetValue> first(Point p) {
        Optional<BACnetValue> v = p.value().or(() -> p.source().filter(ServeConfig.Static.class::isInstance)
                .map(s -> ((ServeConfig.Static) s).value()));
        if (v.isEmpty() && p.min().isPresent() && (p.min().get() > 0 || p.max().orElseThrow() < 0)) {
            return Optional.of(new BACnetValue.Real(p.min().get()));
        }
        return v;
    }
}
