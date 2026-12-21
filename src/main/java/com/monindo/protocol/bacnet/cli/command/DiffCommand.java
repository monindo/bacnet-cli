package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.cli.snapshot.SnapshotDiff;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet diff}: the difference of two snapshots, or of a snapshot and the devices now. */
@Command(name = "diff", description = "Compare two snapshots, or a snapshot and the same devices now (--live): the "
        + "devices, objects and properties added, removed or changed. Local_Date and Local_Time are always left out.")
public final class DiffCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/diff/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "BEFORE", description = "The first snapshot file.")
    private Path before;

    @Parameters(index = "1", paramLabel = "AFTER", arity = "0..1",
            description = "The second snapshot file. Not with --live.")
    private Path after;

    @Option(names = "--live", description = "Compare with the devices of the first snapshot, read now.")
    private boolean live;

    @Option(names = "--ignore", paramLabel = "PROPERTY",
            description = "Leave out this property, such as present-value; repeat it.")
    private List<String> ignore = new ArrayList<>();

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public DiffCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return SCHEMA;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("diff", OUTPUTS);
        if (live == (after != null)) {
            throw new CliException(ExitCode.USAGE, "give a second snapshot or --live, not both");
        }
        Set<String> ignored = new LinkedHashSet<>();
        for (String p : ignore) {
            ignored.add(Snapshot.key(PropertyNames.parse(p)));
        }
        Snapshot a = Snapshots.read(context, before);
        Snapshot b;
        if (live) {
            List<DeviceIdentifier> devices = new ArrayList<>();
            for (Snapshot.Device d : a.devices()) {
                devices.add(DeviceIdentifier.of(d.instance()));
            }
            int max = Math.max(1, a.devices().stream().mapToInt(d -> d.objects().size()).max().orElse(1));
            b = Snapshots.take(context, devices, Math.min(Limits.MAX_OBJECTS, Math.max(max, Limits.OBJECTS)));
        } else {
            b = Snapshots.read(context, after);
        }
        List<SnapshotDiff.Device> diff = SnapshotDiff.compare(a, b, ignored);
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("before", a.taken());
            doc.put("after", b.taken());
            doc.put("equal", diff.isEmpty());
            List<String> allIgnored = new ArrayList<>(SnapshotDiff.ALWAYS_IGNORED);
            ignored.stream().filter(i -> !allIgnored.contains(i)).forEach(allIgnored::add);
            doc.put("ignored", allIgnored);
            List<Object> devices = new ArrayList<>();
            for (SnapshotDiff.Device d : diff) {
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("device", d.instance());
                dm.put("status", d.status().toString());
                List<Object> objects = new ArrayList<>();
                for (SnapshotDiff.Item o : d.objects()) {
                    Map<String, Object> om = new LinkedHashMap<>();
                    om.put("object", Values.object(o.id()));
                    om.put("status", o.status().toString());
                    List<Object> props = new ArrayList<>();
                    for (SnapshotDiff.Property p : o.properties()) {
                        Map<String, Object> pm = new LinkedHashMap<>();
                        pm.put("property", p.property());
                        pm.put("before", p.before().map(Values::json).orElse(null));
                        pm.put("after", p.after().map(Values::json).orElse(null));
                        props.add(pm);
                    }
                    om.put("properties", props);
                    objects.add(om);
                }
                dm.put("objects", objects);
                devices.add(dm);
            }
            doc.put("devices", devices);
            context.println(Json.write(doc, true));
        } else if (diff.isEmpty()) {
            context.println("no difference");
        } else {
            for (SnapshotDiff.Device d : diff) {
                if (d.status() != SnapshotDiff.Status.CHANGED) {
                    context.println("device " + d.instance() + ": " + d.status());
                    continue;
                }
                for (SnapshotDiff.Item o : d.objects()) {
                    String head = "device " + d.instance() + " " + Values.object(o.id());
                    if (o.status() != SnapshotDiff.Status.CHANGED) {
                        context.println(head + ": " + o.status());
                        continue;
                    }
                    for (SnapshotDiff.Property p : o.properties()) {
                        context.println(head + " " + p.property() + ": "
                                + p.before().map(v -> Text.oneLine(Values.plain(v))).orElse("(none)") + " -> "
                                + p.after().map(v -> Text.oneLine(Values.plain(v))).orElse("(none)"));
                    }
                }
            }
        }
        return ExitCode.SUCCESS.code();
    }
}
