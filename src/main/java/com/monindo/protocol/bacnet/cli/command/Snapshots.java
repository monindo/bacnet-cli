package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Takes and reads snapshots. */
final class Snapshots {

    private Snapshots() {
    }

    /**
     * Reads every property of every object of the devices.
     *
     * @param context the run
     * @param devices the devices
     * @param maxObjects the most objects of one device
     * @return the snapshot; a device that cannot be read has an error and no objects
     */
    static Snapshot take(Context context, List<DeviceIdentifier> devices, int maxObjects)
            throws InterruptedException {
        Session session = context.session();
        String taken = Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString();
        List<Snapshot.Device> out = new ArrayList<>();
        int step = 0;
        for (DeviceIdentifier dev : devices) {
            context.host().progress().step("device", step++, devices.size());
            Optional<String> address = Changes.address(context, dev).map(Object::toString);
            List<ObjectIdentifier> list;
            try {
                list = session.await(session.client().readObjectList(dev));
            } catch (BACnetException e) {
                context.note("warning: device " + dev.instance() + ": the object list cannot be read: "
                        + Failure.text(e));
                out.add(new Snapshot.Device(dev.instance(), address, List.of(), false, Optional.of(Failure.text(e))));
                continue;
            }
            boolean truncated = list.size() > maxObjects;
            if (truncated) {
                context.note("warning: device " + dev.instance() + " has " + list.size() + " objects; the first "
                        + maxObjects + " are kept");
                list = list.subList(0, maxObjects);
            }
            List<Snapshot.Item> items = new ArrayList<>();
            int failed = 0;
            for (ObjectIdentifier o : list) {
                try {
                    items.add(item(o, Reads.all(context, dev, o)));
                } catch (BACnetException e) {
                    failed++;
                    items.add(new Snapshot.Item(o, "none", Map.of(), Map.of("*", Failure.text(e))));
                }
            }
            if (failed > 0) {
                context.note("warning: device " + dev.instance() + ": " + failed + " objects cannot be read");
            }
            out.add(new Snapshot.Device(dev.instance(), address, items, truncated, Optional.empty()));
        }
        return new Snapshot(taken, context.session().profile().map(p -> p.name()), out);
    }

    private static Snapshot.Item item(ObjectIdentifier o, Reads.AllProperties all) {
        Map<String, BACnetValue> values = new LinkedHashMap<>();
        Map<String, String> errors = new LinkedHashMap<>();
        for (PropertyResult r : all.results()) {
            if (!r.object().equals(o) || r.reference().arrayIndex().isPresent()) {
                continue;
            }
            String key = Snapshot.key(r.reference().property());
            if (r.value().isPresent()) {
                values.put(key, r.value().get());
            } else {
                errors.put(key, Reads.errorText(r.error().orElseThrow()));
            }
        }
        return new Snapshot.Item(o, all.method(), values, errors);
    }

    /** Whether a snapshot left something out: a device with an error, a bound reached or an object not read. */
    static boolean partial(Snapshot s) {
        return s.devices().stream().anyMatch(d -> d.error().isPresent() || d.truncated()
                || d.objects().stream().anyMatch(o -> o.errors().containsKey("*")));
    }

    /**
     * Reads a snapshot file.
     *
     * @param context the run
     * @param file the file, relative to the working directory
     * @return the snapshot
     * @throws CliException with {@link ExitCode#USAGE} when the file cannot be read or is not valid
     */
    static Snapshot read(Context context, Path file) {
        Path path = context.host().directory().resolve(file);
        String text;
        try {
            text = SecureFiles.read(path, Snapshot.MAX_CHARS);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, path + " cannot be read: " + SecureFiles.reason(e));
        }
        return Snapshot.parse(text, path.toString());
    }
}
