package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.ede.EdeSet;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet ede diff}: the points added, removed or changed between two EDE sets. */
@Command(name = "diff", description = "Compare two EDE sets: the points added, removed or changed. A point is one "
        + "object of one device; a change lists each field that differs, with the state texts of the point.")
public final class EdeDiffCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/ede-diff/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    /** The fields that the diff compares, in the order of the file. */
    private static final Map<String, Function<EdePoint, Object>> FIELDS = fields();

    @Parameters(index = "0", paramLabel = "SET-A", description = "The first set: DIR/PREFIX, or the path of its "
            + "PREFIX_EDE.csv file.")
    private Path a;

    @Parameters(index = "1", paramLabel = "SET-B", description = "The second set, in the same form.")
    private Path b;

    @Option(names = "--charset", paramLabel = "NAME", description = "The character set of the files. Default: UTF-8.")
    private String charset;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EdeDiffCommand(Context context) {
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

    private static Map<String, Function<EdePoint, Object>> fields() {
        Map<String, Function<EdePoint, Object>> m = new LinkedHashMap<>();
        m.put("keyname", EdePoint::keyName);
        m.put("object-name", EdePoint::objectName);
        m.put("description", p -> p.description().orElse(null));
        m.put("present-value-default", p -> p.presentValueDefault().orElse(null));
        m.put("min-present-value", p -> p.minPresentValue().orElse(null));
        m.put("max-present-value", p -> p.maxPresentValue().orElse(null));
        m.put("settable", p -> p.settable().orElse(null));
        m.put("supports-cov", p -> p.supportsCov().orElse(null));
        m.put("high-limit", p -> p.highLimit().orElse(null));
        m.put("low-limit", p -> p.lowLimit().orElse(null));
        m.put("unit-code", p -> p.unitCode().isPresent() ? p.unitCode().getAsInt() : null);
        m.put("vendor-address", p -> p.vendorAddress().orElse(null));
        m.put("notification-class", p -> p.notificationClass().isPresent() ? p.notificationClass().getAsInt() : null);
        return m;
    }

    /** One set on the command line: its directory and its prefix. */
    record SetPath(Path dir, String prefix) {
        static SetPath of(Path working, Path p) {
            Path full = working.resolve(p);
            Path file = full.getFileName();
            String name = file == null ? "" : file.toString();
            if (name.toLowerCase(Locale.ROOT).endsWith("_ede.csv")) {
                name = name.substring(0, name.length() - "_ede.csv".length());
            }
            Path dir = full.getParent() == null ? working : full.getParent();
            return new SetPath(dir, name);
        }
    }

    /**
     * A field that differs.
     *
     * @param field the field
     * @param before the value in the first set
     * @param after the value in the second set
     */
    record Change(String field, Object before, Object after) {
    }

    @Override
    public Integer call() {
        OutputFormat format = context.format("ede diff", OUTPUTS);
        SetPath pa = SetPath.of(context.host().directory(), a);
        SetPath pb = SetPath.of(context.host().directory(), b);
        EdeSet sa = EdeCheckCommand.read(pa.dir(), pa.prefix(), EdeCheckCommand.charset(charset), false);
        EdeSet sb = EdeCheckCommand.read(pb.dir(), pb.prefix(), EdeCheckCommand.charset(charset), false);
        Map<String, EdePoint> ma = index(sa);
        Map<String, EdePoint> mb = index(sb);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<String, EdePoint> e : ma.entrySet()) {
            EdePoint other = mb.get(e.getKey());
            if (other == null) {
                rows.add(row(e.getValue(), "removed", List.of()));
                continue;
            }
            List<Change> changes = new ArrayList<>();
            for (Map.Entry<String, Function<EdePoint, Object>> f : FIELDS.entrySet()) {
                Object va = f.getValue().apply(e.getValue());
                Object vb = f.getValue().apply(other);
                if (!Objects.equals(va, vb)) {
                    changes.add(new Change(f.getKey(), va, vb));
                }
            }
            Optional<List<String>> ta = sa.stateTexts(e.getValue());
            Optional<List<String>> tb = sb.stateTexts(other);
            if (!ta.equals(tb)) {
                changes.add(new Change("state-texts", ta.orElse(null), tb.orElse(null)));
            }
            if (!changes.isEmpty()) {
                rows.add(row(e.getValue(), "changed", changes));
            }
        }
        for (Map.Entry<String, EdePoint> e : mb.entrySet()) {
            if (!ma.containsKey(e.getKey())) {
                rows.add(row(e.getValue(), "added", List.of()));
            }
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("pointsA", ma.size());
            doc.put("pointsB", mb.size());
            doc.put("equal", rows.isEmpty());
            doc.put("points", rows);
            context.println(Json.write(doc, true));
        } else if (rows.isEmpty()) {
            context.println("no difference: " + ma.size() + " points");
        } else {
            for (Map<String, Object> r : rows) {
                String head = "device " + r.get("device") + " " + r.get("object");
                if (!r.get("status").equals("changed")) {
                    context.println(head + ": " + r.get("status"));
                    continue;
                }
                for (Object c : (List<?>) r.get("changes")) {
                    Map<?, ?> m = (Map<?, ?>) c;
                    context.println(head + " " + m.get("field") + ": " + Text.oneLine(String.valueOf(m.get("before")))
                            + " -> " + Text.oneLine(String.valueOf(m.get("after"))));
                }
            }
        }
        return ExitCode.SUCCESS.code();
    }

    private static Map<String, EdePoint> index(EdeSet set) {
        Map<String, EdePoint> m = new LinkedHashMap<>();
        for (EdePoint p : set.document().points()) {
            String key = p.deviceInstance() + " " + Values.object(p.object());
            if (m.putIfAbsent(key, p) != null) {
                throw new CliException(ExitCode.USAGE, "the set has two rows for device " + p.deviceInstance() + " "
                        + Values.object(p.object()));
            }
        }
        return m;
    }

    private static Map<String, Object> row(EdePoint p, String status, List<Change> changes) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device", p.deviceInstance());
        m.put("object", Values.object(p.object()));
        m.put("status", status);
        List<Object> list = new ArrayList<>();
        for (Change c : changes) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("field", c.field());
            cm.put("before", c.before());
            cm.put("after", c.after());
            list.add(cm);
        }
        m.put("changes", list);
        return m;
    }
}
