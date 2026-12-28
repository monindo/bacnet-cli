package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet undo}: takes back the writes of one session of the audit trail, after the safety rules. */
@Command(name = "undo", description = "Take back the writes of one session of the audit trail, the last first: "
        + "relinquish a command at its priority, or write the value before the session. A property that holds another value now, "
        + "a request that failed, a relinquish and a request that is not a write are left as they are, and listed. "
        + "Asks for confirmation; --dry-run shows the requests and sends nothing.")
public final class UndoCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/undo/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Option(names = "--session", paramLabel = "ID",
            description = "The session to take back, as 'bacnet audit log' shows it. Default: the last session that "
                    + "changed something and is not an undo.")
    private String session;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public UndoCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "undo");
        gate.checkAllowed();
        OutputFormat format = context.format("undo", OUTPUTS);
        int[] invalid = {0};
        List<Map<String, Object>> lines = AuditCommand.lines(context, true, invalid);
        String target = session;
        if (target == null) {
            for (int i = lines.size() - 1; i >= 0 && target == null; i--) {
                Map<String, Object> m = lines.get(i);
                if ("ok".equals(m.get("result")) && !"undo".equals(m.get("command"))
                        && m.get("session") instanceof String s) {
                    target = s;
                }
            }
            if (target == null) {
                throw new CliException(ExitCode.USAGE, "the audit trail has no change to take back");
            }
        }
        String chosen = target;
        List<Map<String, Object>> ofSession = lines.stream().filter(m -> chosen.equals(m.get("session"))).toList();
        if (ofSession.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "the audit trail has no session " + chosen);
        }
        Session s = context.session();
        Devices devices = new Devices(context);
        Map<List<Object>, Slot> slots = new LinkedHashMap<>();
        List<Object> skipped = new ArrayList<>();
        for (int i = ofSession.size() - 1; i >= 0; i--) {
            Map<String, Object> m = ofSession.get(i);
            Optional<String> reason = Optional.empty();
            if (!"ok".equals(m.get("result"))) {
                reason = Optional.of("the request failed");
            } else if (m.get("service") != null) {
                reason = Optional.of(m.get("service") + " cannot be taken back");
            } else {
                try {
                    reason = takeBack(line(m), devices, slots);
                } catch (IllegalArgumentException | JsonFormatException | CliException e) {
                    reason = Optional.of("the line cannot be read: " + e.getMessage());
                } catch (BACnetException e) {
                    reason = Optional.of("the value now cannot be read: " + Failure.text(e));
                }
            }
            if (reason.isPresent()) {
                Map<String, Object> sk = new LinkedHashMap<>();
                sk.put("time", m.get("time"));
                sk.put("device", m.get("device"));
                sk.put("request", AuditCommand.request(m));
                sk.put("reason", reason.get());
                skipped.add(sk);
                context.note("skipped: " + AuditCommand.request(m) + (m.get("device") == null ? "" : " on device " + m.get("device")) + ": "
                        + reason.get());
            }
        }
        List<Change> plan = slots.values().stream().flatMap(slot -> slot.change(context).stream()).toList();
        SafetyGate.Result result = plan.isEmpty() ? SafetyGate.Result.DRY_RUN : gate.apply(plan, c -> {
            context.trace("WriteProperty " + SafetyGate.describe(c));
            if (c.priority().isPresent()) {
                s.await(s.client().writeProperty(c.device(), c.object(), c.property(), c.value(), c.priority().get()));
            } else {
                s.await(s.client().writeProperty(c.device(), c.object(), c.property(), c.value()));
            }
        });
        if (plan.isEmpty()) {
            context.note("nothing to take back. Nothing was sent.");
        }
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (Change c : plan) {
                Map<String, Object> m = Changes.json(c);
                m.remove("address"); // the schema of undo has no address
                list.add(m);
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("session", chosen);
            doc.put("dryRun", !plan.isEmpty() && result == SafetyGate.Result.DRY_RUN);
            doc.put("sent", !plan.isEmpty() && result == SafetyGate.Result.SENT);
            doc.put("changes", list);
            doc.put("skipped", skipped);
            context.println(Json.write(doc, true));
        } else if (!plan.isEmpty()) {
            Changes.write(context, format, SCHEMA, plan, result);
        }
        return skipped.isEmpty() ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    /** A property without priority, or one priority of a property: what it holds, and what it goes back to. */
    private static final class Slot {

        private final DeviceIdentifier device;
        private final Line line;
        private BACnetValue now;
        private BACnetValue back;
        /** Why the changes of this slot, or the older ones, cannot be taken back. */
        private Optional<String> blocked = Optional.empty();

        Slot(DeviceIdentifier device, Line line) {
            this.device = device;
            this.line = line;
        }

        /** The one write that takes the slot back; empty when it is back already or must stay as it is. */
        Optional<Change> change(Context context) {
            if (back == null || back.equals(now)) {
                return Optional.empty();
            }
            return Optional.of(new Change(device, Changes.address(context, device), line.object(), line.property(),
                    line.priority(), Optional.of(now), back));
        }
    }

    /**
     * Takes back one line of the session, the last first. Nothing is sent here: the lines of one property end in one
     * write of the value before the session, so a value in between never goes to the device again.
     *
     * @return why the line is left as it is, or empty
     */
    private Optional<String> takeBack(Line line, Devices devices, Map<List<Object>, Slot> slots)
            throws BACnetException, InterruptedException {
        if (line.priority().isPresent() && line.sent() instanceof BACnetValue.Null) {
            return Optional.of("a relinquish cannot be taken back: the value before at its priority is not known");
        }
        List<Object> key = List.of(line.device(), line.object(), line.property(), line.priority());
        Slot slot = slots.get(key);
        if (slot == null) {
            DeviceIdentifier dev = devices.resolve(Integer.toString(line.device()), true, Optional.empty()).device();
            slot = new Slot(dev, line);
            // Stays when the read fails: an older line of this slot must not be compared alone.
            slot.blocked = Optional.of("a later change of the session could not be checked");
            slots.put(key, slot);
            PropertyReference read = line.priority().isEmpty() ? line.property()
                    : PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, line.priority().get().level());
            PropertyResult result = Reads.batch(context, dev, List.of(Map.entry(line.object(), read))).get(0);
            slot.now = result.value().orElse(null);
            slot.blocked = Optional.empty();
        }
        if (slot.blocked.isPresent()) {
            return slot.blocked;
        }
        if (line.priority().isPresent()) {
            if (slot.back != null) {
                return Optional.empty(); // the relinquish of a later command takes this one back too
            }
            if (!line.sent().equals(slot.now)) {
                slot.blocked = Optional.of("priority " + line.priority().get().level() + " holds another value now");
                return slot.blocked;
            }
            slot.back = BACnetValue.Null.INSTANCE;
            return Optional.empty();
        }
        if (!line.sent().equals(slot.back == null ? slot.now : slot.back)) {
            slot.blocked = Optional.of(slot.back == null ? "the property holds another value now"
                    : "the property got another value during the session");
        } else if (line.before().isEmpty()) {
            slot.back = null; // the value known so far is one of the session: it must not be sent again
            slot.blocked = Optional.of("the value before is not known");
        } else {
            slot.back = line.before().get();
        }
        return slot.blocked;
    }

    /**
     * One write of the audit trail.
     *
     * @param device the device instance
     * @param object the object
     * @param property the property and its index
     * @param priority the priority, if the write had one
     * @param before the value before, if it was read
     * @param sent the value sent
     */
    record Line(int device, ObjectIdentifier object, PropertyReference property, Optional<Priority> priority,
            Optional<BACnetValue> before, BACnetValue sent) {
    }

    /** Reads one line of the audit trail. */
    static Line line(Map<String, Object> m) throws JsonFormatException {
        int device = number(m.get("device"), "device").intValueExact();
        ObjectIdentifier o = ObjectNames.identifier(string(m.get("object"), "object"));
        PropertyIdentifier p = PropertyNames.parse(string(m.get("property"), "property"));
        PropertyReference ref = m.get("index") == null ? PropertyReference.of(p)
                : PropertyReference.of(p, number(m.get("index"), "index").longValueExact());
        Optional<Priority> priority = m.get("priority") == null ? Optional.empty()
                : Optional.of(Priority.of(number(m.get("priority"), "priority").intValueExact()));
        Optional<BACnetValue> before = m.get("before") == null ? Optional.empty()
                : Optional.of(BACnetJson.readValue(Json.write(m.get("before"), false), ValueParser.JSON_LIMITS));
        BACnetValue sent = BACnetJson.readValue(Json.write(m.get("sent"), false), ValueParser.JSON_LIMITS);
        return new Line(device, o, ref, priority, before, sent);
    }

    private static BigDecimal number(Object o, String field) {
        if (o instanceof BigDecimal d) {
            return d;
        }
        if (o instanceof Long l) {
            return BigDecimal.valueOf(l);
        }
        throw new IllegalArgumentException("the field " + field + " is not a number");
    }

    private static String string(Object o, String field) {
        if (o instanceof String s) {
            return s;
        }
        throw new IllegalArgumentException("the field " + field + " is not a text");
    }
}
