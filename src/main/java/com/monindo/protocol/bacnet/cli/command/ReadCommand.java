package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.resolve.PointsFile;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet read}: the properties of an object, or the points of a file. */
@Command(name = "read", description = "Read properties of an object (default: present-value), or the points of a "
        + "file. Several properties go in one request when the device can.")
public final class ReadCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/read/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address "
                    + "(192.0.2.30[:port]).")
    private String device;

    @Parameters(index = "1", arity = "0..1", paramLabel = "OBJECT",
            description = "The object: analog-input,1, ai:1, AI1 or its name. Not with --points.")
    private String object;

    @Parameters(index = "2..*", arity = "0..*", paramLabel = "PROPERTY",
            description = "The properties: names (present-value), short forms (pv, sf, pa, name, desc) or numbers.")
    private List<String> properties = new ArrayList<>();

    @Option(names = "--index", paramLabel = "N",
            description = "The array index, 0 to 4294967295, with one property: 0 gives the size of the array.")
    private Long index;

    @Option(names = "--points", paramLabel = "FILE",
            description = "Read the points of a file: CSV (object,property) or YAML (.yaml), at most 10000 points.")
    private Path points;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ReadCommand(Context context) {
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
        OutputFormat format = context.format("read", OUTPUTS);
        if ((object == null) == (points == null)) {
            throw new CliException(ExitCode.USAGE, "give an OBJECT or --points, not both");
        }
        if (points != null && !properties.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "with --points, the properties are in the file");
        }
        if (index != null && (index < 0 || index > 0xFFFF_FFFFL || properties.size() > 1 || points != null)) {
            throw new CliException(ExitCode.USAGE, "--index: 0 to 4294967295, with one property");
        }
        Session session = context.session();
        Devices.Target target = new Devices(context).resolve(device, false, remote.remote());
        DeviceIdentifier dev = target.device();
        ObjectResolver objects = new ObjectResolver(context);
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        if (points != null) {
            for (PointsFile.Point p : PointsFile.read(points)) {
                try {
                    refs.add(Map.entry(objects.resolve(dev, p.object(), false),
                            PropertyReference.of(p.property().map(PropertyNames::parse)
                                    .orElse(PropertyIdentifier.PRESENT_VALUE))));
                } catch (CliException e) {
                    throw new CliException(e.exitCode(), p.where() + ": " + e.getMessage());
                }
            }
        } else {
            ObjectIdentifier o = objects.resolve(dev, object, false);
            List<String> names = properties.isEmpty() ? List.of("pv") : properties;
            for (String n : names) {
                PropertyIdentifier p = PropertyNames.parse(n);
                refs.add(Map.entry(o, index == null ? PropertyReference.of(p) : PropertyReference.of(p, index)));
            }
        }
        List<PropertyResult> results = new ArrayList<>();
        if (refs.size() == 1) {
            Map.Entry<ObjectIdentifier, PropertyReference> r = refs.get(0);
            context.trace("ReadProperty " + Values.object(r.getKey()) + " " + Reads.property(r.getValue()));
            try {
                BACnetValue v = session.await(session.client().readProperty(dev, r.getKey(), r.getValue()));
                results.add(PropertyResult.success(r.getKey(), r.getValue(), v));
            } catch (BACnetErrorException e) {
                results.add(PropertyResult.failure(r.getKey(), r.getValue(), e.error()));
            }
        } else {
            results.addAll(Reads.batch(context, dev, refs));
        }
        write(format, dev, results);
        ExitCode code = Reads.exit(results);
        if (code == ExitCode.DEVICE_ERROR) {
            PropertyResult first = results.get(0);
            context.diagnostic("bacnet: device " + dev.instance() + " refused the read of " + Values.object(
                    first.object()) + " " + Reads.property(first.reference()) + ": "
                    + Reads.errorText(first.error().orElseThrow()));
        } else if (code == ExitCode.PARTIAL) {
            context.note("note: " + results.stream().filter(r -> !r.isSuccess()).count() + " of " + results.size()
                    + " properties failed: see the error of each");
        }
        return code.code();
    }

    private void write(OutputFormat format, DeviceIdentifier dev, List<PropertyResult> results)
            throws InterruptedException {
        switch (format) {
            case JSON -> {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("results", results.stream().map(Reads::result).toList());
                context.println(Json.write(doc, true));
            }
            case CSV -> {
                context.print(Csv.line(List.of("object", "property", "index", "value", "error")));
                for (PropertyResult r : results) {
                    context.print(Csv.line(Arrays.asList(Values.object(r.object()),
                            r.reference().property().name(),
                            r.reference().arrayIndex().isPresent() ? r.reference().arrayIndex().getAsLong() : null,
                            r.value().map(Values::plain).map(Text::escape).orElse(null),
                            r.error().map(Reads::errorText).orElse(null))));
                }
            }
            default -> {
                Map<ObjectIdentifier, Values.Labels> labels = Reads.labels(context, dev,
                        results.stream().map(PropertyResult::object).toList());
                Table t = new Table("OBJECT", "PROPERTY", "VALUE");
                for (PropertyResult r : results) {
                    t.row(Values.object(r.object()), Reads.property(r.reference()), r.value()
                            .map(v -> Values.display(r.object().type(), r.reference().property(), v,
                                    labels.getOrDefault(r.object(), Values.Labels.NONE)))
                            .orElseGet(() -> "error " + Reads.errorText(r.error().orElseThrow())));
                }
                context.print(t.render());
            }
        }
    }
}
