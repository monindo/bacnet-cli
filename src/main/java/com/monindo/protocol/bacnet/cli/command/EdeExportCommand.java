package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.client.EdeCollector;
import com.monindo.protocol.bacnet.ede.Ede;
import com.monindo.protocol.bacnet.ede.EdeDocument;
import com.monindo.protocol.bacnet.ede.EdeFile;
import com.monindo.protocol.bacnet.ede.EdeHeader;
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeStateText;
import com.monindo.protocol.bacnet.ede.EdeWriteOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet ede export}: the EDE set of one or more devices, read from the devices. */
@Command(name = "export", description = "Write the EDE set of devices: read the objects of each device, then write "
        + "the four files PREFIX_EDE.csv, PREFIX_StateTexts.csv, PREFIX_Units.csv and PREFIX_ObjTypes.csv. It only "
        + "reads the devices. Exit code 6 when a device fails; the others are in the files.")
public final class EdeExportCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/ede-export/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(arity = "0..*", paramLabel = "DEVICE",
            description = "The devices: an instance (1001), @<name>, a site alias, or an address (192.0.2.30).")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a Who-Is, instead of a list.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to collect the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--dir", required = true, paramLabel = "DIR",
            description = "The directory of the files; it is made when it does not exist.")
    private Path dir;

    @Option(names = "--prefix", required = true, paramLabel = "PREFIX",
            description = "The prefix of the file names, as in PREFIX_EDE.csv.")
    private String prefix;

    @Option(names = "--max-points", paramLabel = "N",
            description = "The most objects read from one device, 1 to 100000. Default: 10000; a device with more "
                    + "fails.")
    private Integer maxPoints;

    @Option(names = "--force", description = "Write over the files of the set when they exist.")
    private boolean force;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EdeExportCommand(Context context) {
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

    /** The result of one device. */
    private record Result(int device, Optional<EdeSet> set, Optional<String> error, ExitCode code) {
    }

    @Override
    public Integer call() throws InterruptedException, IOException {
        OutputFormat format = context.format("ede export", OUTPUTS);
        if (all == !devices.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "give the devices, or --all");
        }
        if (wait != null && !all) {
            throw new CliException(ExitCode.USAGE, "--wait goes with --all");
        }
        int max = maxPoints == null ? Limits.EDE_POINTS : maxPoints;
        if (max < 1 || max > Limits.MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max-points: must be 1 to " + Limits.MAX_OBJECTS);
        }
        Path target = context.host().directory().resolve(dir);
        List<Path> files = new ArrayList<>();
        for (EdeFile f : EdeFile.values()) {
            try {
                files.add(target.resolve(f.fileName(prefix)));
            } catch (IllegalArgumentException e) {
                throw new CliException(ExitCode.USAGE, "'" + Text.escape(prefix) + "' is not an EDE prefix: "
                        + Text.oneLine(e.getMessage()));
            }
        }
        if (!force) {
            for (Path f : files) {
                if (Files.exists(f)) {
                    throw new CliException(ExitCode.USAGE, f + " exists: give --force to write over the set");
                }
            }
        }
        Session session = context.session();
        List<Integer> instances = all ? discover(session) : resolve();
        List<Result> results = new ArrayList<>();
        for (int instance : instances) {
            context.host().progress().step("device", results.size(), instances.size());
            results.add(collect(session, instance, max));
        }
        List<EdeSet> sets = results.stream().flatMap(r -> r.set().stream()).toList();
        if (sets.isEmpty()) {
            Result first = results.get(0);
            throw new CliException(first.code(), "no device gave its EDE set: device " + first.device() + ": "
                    + first.error().orElse(""));
        }
        EdeSet merged = merge(sets, prefix);
        Files.createDirectories(target);
        Ede.writeSet(merged, target, prefix, EdeWriteOptions.DEFAULT);
        write(format, results, files, merged);
        return results.size() == sets.size() ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    private List<Integer> resolve() throws InterruptedException {
        TreeSet<Integer> instances = new TreeSet<>();
        Devices resolver = new Devices(context);
        for (String d : devices) {
            try {
                instances.add(resolver.resolve(d, false, Optional.empty()).device().instance());
            } catch (BACnetException e) {
                throw new CliException(ExitCode.of(e), "device '" + Text.escape(d) + "': "
                        + Text.oneLine(e.getMessage()));
            }
        }
        return new ArrayList<>(instances);
    }

    private List<Integer> discover(Session session) throws InterruptedException {
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        context.note("Who-Is, waiting " + Durations.format(window) + " for the answers");
        List<DiscoveredDevice> found;
        try {
            found = session.await(session.client().discover(window), window);
        } catch (BACnetException e) {
            throw new CliException(ExitCode.of(e), "the discovery failed: " + Text.oneLine(e.getMessage()));
        }
        TreeSet<Integer> instances = new TreeSet<>();
        found.forEach(d -> instances.add(d.device().instance()));
        if (instances.isEmpty()) {
            throw new CliException(ExitCode.NO_ANSWER, "no device answered. Check --bind and --broadcast, or run "
                    + "'bacnet doctor'");
        }
        List<Integer> list = new ArrayList<>(instances);
        if (list.size() > Limits.DEVICES) {
            context.diagnostic("bacnet: " + list.size() + " devices answered; the export keeps the first "
                    + Limits.DEVICES);
            list = list.subList(0, Limits.DEVICES);
        }
        return list;
    }

    private Result collect(Session session, int instance, int max) throws InterruptedException {
        context.note("device " + instance + ": reading its objects");
        try {
            EdeSet set = session.await(EdeCollector.collect(session.client(), DeviceIdentifier.of(instance), max));
            return new Result(instance, Optional.of(set), Optional.empty(), ExitCode.SUCCESS);
        } catch (BACnetOverloadException e) {
            String error = "the device has more than " + max + " objects: give --max-points";
            context.diagnostic("bacnet: device " + instance + ": " + error);
            return new Result(instance, Optional.empty(), Optional.of(error), ExitCode.PARTIAL);
        } catch (BACnetException e) {
            String error = Text.oneLine(e.getMessage());
            context.diagnostic("bacnet: device " + instance + ": " + error);
            return new Result(instance, Optional.empty(), Optional.of(error), ExitCode.of(e));
        }
    }

    /**
     * One set from the sets of several devices. The state-text rows are numbered again from 1; two rows with the
     * same texts become one, unless one is used by binary points and the other by points of another type.
     */
    static EdeSet merge(List<EdeSet> sets, String prefix) {
        if (sets.size() == 1) {
            return sets.get(0);
        }
        record Row(boolean binary, List<String> texts) {
        }
        Map<Row, Integer> rows = new LinkedHashMap<>();
        List<EdePoint> points = new ArrayList<>();
        for (EdeSet set : sets) {
            Map<Integer, List<String>> texts = new HashMap<>();
            set.stateTexts().forEach(r -> texts.put(r.reference(), r.texts()));
            for (EdePoint p : set.document().points()) {
                if (p.stateTextReference().isEmpty() || !texts.containsKey(p.stateTextReference().getAsInt())) {
                    points.add(p);
                    continue;
                }
                Row row = new Row(binary(p.object().type()), texts.get(p.stateTextReference().getAsInt()));
                int reference = rows.computeIfAbsent(row, r -> rows.size() + 1);
                points.add(p.toBuilder().stateTextReference(reference).build());
            }
        }
        List<EdeStateText> stateTexts = new ArrayList<>();
        rows.forEach((row, reference) -> stateTexts.add(new EdeStateText(reference, row.texts())));
        EdeHeader h = sets.get(0).document().header();
        EdeHeader header = new EdeHeader(prefix, h.referenceVersion(), h.lastChanged(), h.author());
        return EdeSet.of(new EdeDocument(header, points), stateTexts);
    }

    private static boolean binary(ObjectType type) {
        return type.equals(ObjectType.BINARY_INPUT) || type.equals(ObjectType.BINARY_OUTPUT)
                || type.equals(ObjectType.BINARY_VALUE);
    }

    private void write(OutputFormat format, List<Result> results, List<Path> files, EdeSet merged) {
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("directory", dir.toString());
            doc.put("prefix", prefix);
            doc.put("files", files.stream().map(f -> String.valueOf(f.getFileName())).toList());
            doc.put("points", merged.document().points().size());
            List<Object> list = new ArrayList<>();
            for (Result r : results) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", r.device());
                m.put("points", r.set().map(s -> s.document().points().size()).orElse(null));
                m.put("error", r.error().orElse(null));
                list.add(m);
            }
            doc.put("devices", list);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("DEVICE", "POINTS", "RESULT");
            for (Result r : results) {
                t.row(r.device(), r.set().map(s -> String.valueOf(s.document().points().size())).orElse(""),
                        r.error().orElse("ok"));
            }
            context.print(t.render());
            context.note("wrote " + merged.document().points().size() + " points to " + files.get(0) + " and the "
                    + "three other files of the set");
        }
    }
}
