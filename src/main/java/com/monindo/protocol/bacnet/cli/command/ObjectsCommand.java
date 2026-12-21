package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet objects}: the objects of a device, with their names, and their values as an option. */
@Command(name = "objects", description = "List the objects of a device with their names; with --values, also their "
        + "present value, status flags and reliability. Fills the cache of names.")
public final class ObjectsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/objects/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--type", paramLabel = "TYPE",
            description = "Only the objects of this type: a name (analog-input), an abbreviation (ai) or a number.")
    private String type;

    @Option(names = "--max", paramLabel = "N",
            description = "The most objects in the output, 1 to 100000. Default: 10000; beyond it, exit code 6.")
    private Integer max;

    @Option(names = "--values", description = "Also read present-value, status-flags and reliability.")
    private boolean values;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ObjectsCommand(Context context) {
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

    private record Row(ObjectIdentifier object, Optional<String> name, Optional<BACnetValue> value,
            Optional<BACnetValue> flags, Optional<BACnetValue> reliability) {
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("objects", OUTPUTS);
        Optional<ObjectType> only = Optional.ofNullable(type).map(ObjectNames::type);
        int limit = max == null ? Limits.OBJECTS : max;
        if (limit < 1 || limit > Limits.MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max: must be 1 to " + Limits.MAX_OBJECTS);
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        context.trace("read the object list of device " + dev.instance());
        List<ObjectIdentifier> all = session.await(session.client().readObjectList(dev));
        boolean truncated = all.size() > limit;
        List<ObjectIdentifier> list = (truncated ? all.subList(0, limit) : all).stream()
                .filter(o -> only.map(t -> o.type().equals(t)).orElse(true)).toList();
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        for (ObjectIdentifier o : list) {
            refs.add(Reads.ref(o, PropertyIdentifier.OBJECT_NAME));
            if (values) {
                refs.add(Reads.ref(o, PropertyIdentifier.PRESENT_VALUE));
                refs.add(Reads.ref(o, PropertyIdentifier.STATUS_FLAGS));
                refs.add(Reads.ref(o, PropertyIdentifier.RELIABILITY));
            }
        }
        Map<ObjectIdentifier, Map<String, BACnetValue>> read = new HashMap<>();
        boolean namesFailed = false;
        if (!refs.isEmpty()) {
            for (PropertyResult r : Reads.batch(context, dev, refs)) {
                if (r.value().isPresent()) {
                    read.computeIfAbsent(r.object(), k -> new HashMap<>()).put(r.reference().property().name(),
                            r.value().get());
                } else if (r.reference().property().equals(PropertyIdentifier.OBJECT_NAME)) {
                    namesFailed = true;
                }
            }
        }
        List<Row> rows = new ArrayList<>();
        for (ObjectIdentifier o : list) {
            Map<String, BACnetValue> m = read.getOrDefault(o, Map.of());
            rows.add(new Row(o, Optional.ofNullable(m.get("object-name"))
                    .filter(BACnetValue.CharacterString.class::isInstance)
                    .map(v -> ((BACnetValue.CharacterString) v).text()),
                    Optional.ofNullable(m.get("present-value")), Optional.ofNullable(m.get("status-flags")),
                    Optional.ofNullable(m.get("reliability"))));
        }
        if (only.isEmpty() && !truncated) {
            boolean cut = session.cacheObjects(dev.instance(), rows.stream()
                    .map(r -> new SiteCache.Entry(r.object(), r.name())).toList());
            if (cut) {
                context.note("note: the cache keeps the first " + Limits.CACHE_OBJECTS + " objects");
            }
        }
        write(format, dev, rows, truncated ? limit : 0);
        if (truncated) {
            context.note("note: device " + dev.instance() + " has " + all.size() + " objects; the output has the first "
                    + limit);
            return ExitCode.PARTIAL.code();
        }
        if (namesFailed) {
            context.note("note: some names could not be read");
        }
        return ExitCode.SUCCESS.code();
    }

    private void write(OutputFormat format, DeviceIdentifier dev, List<Row> rows, int truncated)
            throws InterruptedException {
        switch (format) {
            case JSON -> {
                List<Object> list = new ArrayList<>();
                for (Row r : rows) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("object", Values.object(r.object()));
                    m.put("type", r.object().type().name());
                    m.put("instance", r.object().instance());
                    m.put("name", r.name().orElse(null));
                    if (values) {
                        m.put("presentValue", r.value().map(Values::json).orElse(null));
                        m.put("statusFlags", r.flags().map(Values::json).orElse(null));
                        m.put("reliability", r.reliability().map(Values::json).orElse(null));
                        m.put("presentValueText", r.value().map(v -> Values.display(r.object().type(),
                                PropertyIdentifier.PRESENT_VALUE, v, Values.Labels.NONE)).orElse(null));
                        m.put("reliabilityText", r.reliability().map(v -> Values.display(r.object().type(),
                                PropertyIdentifier.RELIABILITY, v, Values.Labels.NONE)).orElse(null));
                    }
                    list.add(m);
                }
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("objects", list);
                if (truncated > 0) {
                    doc.put("truncated", Map.of("limit", truncated));
                }
                context.println(Json.write(doc, true));
            }
            case CSV -> {
                context.print(Csv.line(values ? List.of("object", "name", "present-value", "status-flags",
                        "reliability") : List.of("object", "name")));
                for (Row r : rows) {
                    List<Object> f = new ArrayList<>(Arrays.asList(Values.object(r.object()),
                            r.name().map(Text::escape).orElse(null)));
                    if (values) {
                        f.add(r.value().map(Values::plain).map(Text::escape).orElse(null));
                        f.add(r.flags().map(Values::plain).orElse(null));
                        f.add(r.reliability().map(Values::plain).orElse(null));
                    }
                    context.print(Csv.line(f));
                }
            }
            default -> {
                Map<ObjectIdentifier, Values.Labels> labels = values
                        ? Reads.labels(context, dev, rows.stream().map(Row::object).toList()) : Map.of();
                Table t = values ? new Table("OBJECT", "NAME", "PRESENT-VALUE", "STATUS", "RELIABILITY")
                        : new Table("OBJECT", "NAME");
                for (Row r : rows) {
                    if (values) {
                        Values.Labels l = labels.getOrDefault(r.object(), Values.Labels.NONE);
                        t.row(Values.object(r.object()), r.name().orElse(""),
                                r.value().map(v -> Values.display(r.object().type(), PropertyIdentifier.PRESENT_VALUE,
                                        v, l)).orElse(""),
                                r.flags().map(v -> Values.display(r.object().type(), PropertyIdentifier.STATUS_FLAGS,
                                        v, l)).orElse(""),
                                r.reliability().map(v -> Values.display(r.object().type(),
                                        PropertyIdentifier.RELIABILITY, v, l)).orElse(""));
                    } else {
                        t.row(Values.object(r.object()), r.name().orElse(""));
                    }
                }
                context.print(t.render());
            }
        }
    }
}
