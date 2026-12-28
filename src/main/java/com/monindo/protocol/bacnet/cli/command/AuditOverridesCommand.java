package com.monindo.protocol.bacnet.cli.command;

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
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet audit overrides}: what holds a point away from its automatic control. */
@Command(name = "overrides", description = "List each occupied priority slot, each object out of service, and each "
        + "object whose Status_Flags show a fault or an override. A slot at a priority of --priorities (default: 8, "
        + "the manual operator), an object out of service, a fault and an override are flagged.")
public final class AuditOverridesCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/audit-overrides/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE", arity = "0..*",
            description = "The devices: instances (1001), @Name, aliases of the site, or addresses.")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a discovery.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to wait for the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--priorities", paramLabel = "LIST", split = ",",
            description = "The priorities to flag, 1 to 16, separated by commas. Default: 8.")
    private List<Integer> priorities = new ArrayList<>(List.of(8));

    @Option(names = "--max-objects", paramLabel = "N",
            description = "The most objects of one device, 1 to 100000. Default: 10000.")
    private Integer maxObjects;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuditOverridesCommand(Context context) {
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

    /**
     * One finding.
     *
     * @param device the device
     * @param object the object
     * @param name the name of the object, escaped, or empty
     * @param kind {@code priority}, {@code out-of-service}, {@code fault} or {@code overridden}
     * @param priority the priority of the slot, or 0
     * @param value the value at the slot, or {@code null}
     * @param flagged whether the finding is flagged
     */
    record Finding(int device, ObjectIdentifier object, String name, String kind, int priority, BACnetValue value,
            boolean flagged) {
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("audit overrides", OUTPUTS);
        Set<Integer> flag = new TreeSet<>(priorities);
        if (flag.isEmpty() || flag.stream().anyMatch(p -> p < 1 || p > 16)) {
            throw new CliException(ExitCode.USAGE, "--priorities: numbers 1 to 16");
        }
        int max = maxObjects == null ? Limits.OBJECTS : maxObjects;
        if (max < 1 || max > Limits.MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max-objects: must be 1 to " + Limits.MAX_OBJECTS);
        }
        List<DeviceIdentifier> targets = Targets.of(context, devices, all, wait, "audit overrides");
        List<Finding> findings = new ArrayList<>();
        List<Object> errors = new ArrayList<>();
        int checked = 0;
        int step = 0;
        for (DeviceIdentifier dev : targets) {
            context.host().progress().step("device", step++, targets.size());
            try {
                checked += scan(dev, max, flag, findings);
            } catch (BACnetException e) {
                context.note("warning: device " + dev.instance() + " cannot be read: " + Failure.text(e));
                errors.add(Map.of("device", dev.instance(), "error", Failure.json(e)));
            }
        }
        long flagged = findings.stream().filter(Finding::flagged).count();
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("devices", targets.size());
            doc.put("objects", checked);
            doc.put("priorities", List.copyOf(flag));
            doc.put("flagged", flagged);
            List<Object> list = new ArrayList<>();
            for (Finding f : findings) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", f.device());
                m.put("object", Values.object(f.object()));
                m.put("name", f.name().isEmpty() ? null : f.name());
                m.put("kind", f.kind());
                m.put("priority", f.priority() == 0 ? null : f.priority());
                m.put("value", f.value() == null ? null : Values.json(f.value()));
                m.put("flagged", f.flagged());
                list.add(m);
            }
            doc.put("findings", list);
            doc.put("errors", errors);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("DEVICE", "OBJECT", "NAME", "KIND", "DETAIL", "FLAG");
            for (Finding f : findings) {
                t.row(f.device(), Values.object(f.object()), f.name(), f.kind(),
                        f.priority() == 0 ? "" : "priority " + f.priority() + " = "
                                + Text.oneLine(Values.plain(f.value())), f.flagged() ? "yes" : "");
            }
            context.print(t.render());
            context.note(findings.size() + " findings, " + flagged + " flagged, in " + checked + " objects of "
                    + targets.size() + " devices");
        }
        return errors.isEmpty() ? ExitCode.SUCCESS.code()
                : Failure.exit(targets.size() - errors.size(), ExitCode.DEVICE_ERROR);
    }

    private int scan(DeviceIdentifier dev, int max, Set<Integer> flag, List<Finding> findings)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        List<ObjectIdentifier> list = session.await(session.client().readObjectList(dev));
        if (list.size() > max) {
            context.note("warning: device " + dev.instance() + " has " + list.size() + " objects; the first " + max
                    + " are checked");
            list = list.subList(0, max);
        }
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        for (ObjectIdentifier o : list) {
            refs.add(Reads.ref(o, PropertyIdentifier.OBJECT_NAME));
            refs.add(Reads.ref(o, PropertyIdentifier.STATUS_FLAGS));
            refs.add(Reads.ref(o, PropertyIdentifier.OUT_OF_SERVICE));
            refs.add(Reads.ref(o, PropertyIdentifier.PRIORITY_ARRAY));
        }
        List<PropertyResult> r = Reads.batch(context, dev, refs);
        for (int i = 0; i < list.size(); i++) {
            ObjectIdentifier o = list.get(i);
            String name = r.get(4 * i).value().filter(v -> v instanceof BACnetValue.CharacterString)
                    .map(v -> Text.oneLine(((BACnetValue.CharacterString) v).text())).orElse("");
            r.get(4 * i + 3).value().filter(v -> v instanceof BACnetValue.ValueList).ifPresent(v -> {
                List<BACnetValue> slots = ((BACnetValue.ValueList) v).values();
                for (int p = 0; p < slots.size() && p < 16; p++) {
                    if (!(slots.get(p) instanceof BACnetValue.Null)) {
                        findings.add(new Finding(dev.instance(), o, name, "priority", p + 1, slots.get(p),
                                flag.contains(p + 1)));
                    }
                }
            });
            boolean oos = r.get(4 * i + 2).value().filter(v -> v instanceof BACnetValue.Bool b && b.value())
                    .isPresent();
            if (oos) {
                findings.add(new Finding(dev.instance(), o, name, "out-of-service", 0, null, true));
            }
            r.get(4 * i + 1).value().filter(v -> v instanceof BACnetValue.BitString).ifPresent(v -> {
                BACnetValue.BitString b = (BACnetValue.BitString) v;
                if (b.length() > 1 && b.get(1)) {
                    findings.add(new Finding(dev.instance(), o, name, "fault", 0, null, true));
                }
                if (b.length() > 2 && b.get(2)) {
                    findings.add(new Finding(dev.instance(), o, name, "overridden", 0, null, true));
                }
            });
        }
        return list.size();
    }
}
