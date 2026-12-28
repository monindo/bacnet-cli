package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryParameters;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditLogRecordResult;
import com.monindo.protocol.bacnet.type.AuditNotification;
import com.monindo.protocol.bacnet.type.AuditOperationFlags;
import com.monindo.protocol.bacnet.type.AuditQueryBySource;
import com.monindo.protocol.bacnet.type.AuditQueryByTarget;
import com.monindo.protocol.bacnet.type.AuditTimeDatum;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet audit-query}: the records of an audit log of a device, with AuditLogQuery. */
@Command(name = "audit-query", description = "Ask an Audit Log object of a device who did what (AuditLogQuery): the "
        + "operations on one target device, or those of one source device. It changes nothing. The records of the "
        + "changes that this program made are in 'bacnet audit log'.")
public final class AuditQueryCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/audit-query/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    /** The operations of an audit record, by their number. */
    static final List<String> OPERATIONS = List.of("read", "write", "create", "delete", "life-safety",
            "acknowledge-alarm", "device-disable-comm", "device-enable-comm", "device-reset", "device-backup",
            "device-restore", "subscription", "notification", "auditing-failure", "network-changes", "general");
    private static final List<String> RESULTS = List.of("all", "succeeded", "failed");
    private static final int PAGE = 50;
    private static final int DEFAULT_LIMIT = 1000;

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "AUDIT-LOG", description = "The audit log: audit-log,1 or its name.")
    private String object;

    @Option(names = "--target", paramLabel = "N",
            description = "Show the operations on the device with this instance.")
    private Long target;

    @Option(names = "--source", paramLabel = "N",
            description = "Show the operations that the device with this instance asked for.")
    private Long source;

    @Option(names = "--object", paramLabel = "OBJECT",
            description = "Only the operations on this object of the target, or of this object of the source: "
                    + "analog-value,10 or av:10.")
    private String only;

    @Option(names = "--property", paramLabel = "PROPERTY", description = "With --target: only this property.")
    private String property;

    @Option(names = "--priority", paramLabel = "N", description = "With --target: only this write priority, 1 to 16.")
    private Long priority;

    @Option(names = "--operation", paramLabel = "NAME", split = ",",
            description = "Only these operations: read, write, create, delete, life-safety, acknowledge-alarm, "
                    + "device-disable-comm, device-enable-comm, device-reset, device-backup, device-restore, "
                    + "subscription, notification, auditing-failure, network-changes or general.")
    private List<String> operations = new ArrayList<>();

    @Option(names = "--result", paramLabel = "RESULT",
            description = "Only the operations with this result: all, succeeded or failed. Default: all.")
    private String result = "all";

    @Option(names = "--from-sequence", paramLabel = "N",
            description = "Start at the record with this sequence number. Default: the first record.")
    private Long start;

    @Option(names = "--limit", paramLabel = "N", description = "The most records to read, 1 to 100000. Default: 1000.")
    private Long limit;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuditQueryCommand(Context context) {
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
        OutputFormat format = context.format("audit-query", OUTPUTS);
        AuditLogQueryParameters query = query();
        Numbers.check(start, "--from-sequence", 0, Long.MAX_VALUE);
        Numbers.check(limit, "--limit", 1, 100_000);
        long most = limit == null ? DEFAULT_LIMIT : limit;
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier log = new ObjectResolver(context).resolve(dev, object, false);
        if (!log.type().equals(ObjectType.AUDIT_LOG)) {
            throw new CliException(ExitCode.USAGE, Values.object(log) + " is not an audit log");
        }
        Session session = context.session();
        List<Map<String, Object>> rows = new ArrayList<>();
        Optional<Long> next = Optional.ofNullable(start);
        boolean more = true;
        while (more && rows.size() < most) {
            int count = (int) Math.min(PAGE, most - rows.size());
            context.trace("AuditLogQuery " + Values.object(log) + next.map(n -> " from " + n).orElse(""));
            AuditLogQueryAck ack = session.await(session.client().auditLogQuery(dev,
                    new AuditLogQueryRequest(log, query, next, count)));
            long last = -1;
            for (AuditLogRecordResult r : ack.records()) {
                if (rows.size() < most) {
                    rows.add(json(r));
                }
                last = Math.max(last, r.sequenceNumber());
            }
            more = !ack.noMoreItems();
            if (more && (last < 0 || next.isPresent() && last < next.get())) {
                throw new CliException(ExitCode.DEVICE_ERROR, "the audit log says that it has more records, and gives "
                        + "none after sequence number " + next.map(String::valueOf).orElse("0"));
            }
            next = Optional.of(last + 1);
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("object", Values.object(log));
            doc.put("count", rows.size());
            doc.put("records", rows);
            doc.put("truncated", more ? Map.of("limit", most) : null);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("SEQUENCE", "TIME", "OPERATION", "SOURCE", "TARGET", "VALUE", "RESULT");
            for (Map<String, Object> r : rows) {
                t.row(r.get("sequence"), r.get("time"), text(r.get("kind").equals("notification") ? r.get("operation")
                        : r.get("kind")), text(r.get("sourceDevice")) + part(r.get("sourceObject")),
                        text(r.get("targetDevice")) + part(r.get("targetObject")) + part(r.get("targetProperty")),
                        text(r.get("valueText")), r.get("error") == null
                        ? r.get("kind").equals("notification") ? "ok" : "" : r.get("error"));
            }
            context.print(t.render());
        }
        return more ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }

    private static String text(Object o) {
        return o == null ? "" : Text.escape(o.toString());
    }

    private static String part(Object o) {
        return o == null ? "" : " " + Text.escape(o.toString());
    }

    private AuditLogQueryParameters query() {
        if ((target == null) == (source == null)) {
            throw new CliException(ExitCode.USAGE, "give --target or --source");
        }
        if (source != null && (property != null || priority != null)) {
            throw new CliException(ExitCode.USAGE, "--property and --priority go with --target");
        }
        Numbers.check(target, "--target", 0, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        Numbers.check(source, "--source", 0, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        Numbers.check(priority, "--priority", 1, 16);
        int filter = RESULTS.indexOf(Ascii.lower(result));
        if (filter < 0) {
            throw new CliException(ExitCode.USAGE, "--result: expected all, succeeded or failed");
        }
        boolean[] on = new boolean[OPERATIONS.size()];
        for (String o : operations) {
            int i = OPERATIONS.indexOf(Ascii.lower(o.strip()));
            if (i < 0) {
                throw new CliException(ExitCode.USAGE, "--operation: '" + Text.escape(o) + "' is not one of "
                        + String.join(", ", OPERATIONS));
            }
            on[i] = true;
        }
        Optional<AuditOperationFlags> flags = operations.isEmpty() ? Optional.empty()
                : Optional.of(new AuditOperationFlags(on[0], on[1], on[2], on[3], on[4], on[5], on[6], on[7], on[8],
                        on[9], on[10], on[11], on[12], on[13], on[14], on[15], Set.of()));
        Optional<ObjectIdentifier> o = Optional.ofNullable(only).map(ObjectNames::identifier);
        if (target != null) {
            return new AuditLogQueryParameters.OfByTarget(new AuditQueryByTarget(
                    ObjectIdentifier.of(ObjectType.DEVICE, target.intValue()), Optional.empty(), o,
                    Optional.ofNullable(property).map(PropertyNames::parse), Optional.empty(),
                    Optional.ofNullable(priority), flags, filter));
        }
        return new AuditLogQueryParameters.OfBySource(new AuditQueryBySource(
                ObjectIdentifier.of(ObjectType.DEVICE, source.intValue()), Optional.empty(), o, flags, filter));
    }

    private static Map<String, Object> json(AuditLogRecordResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sequence", r.sequenceNumber());
        m.put("time", Times.dateTime(r.logRecord().timestamp().date(), r.logRecord().timestamp().time()));
        switch (r.logRecord().logDatum()) {
            case AuditTimeDatum.OfAuditNotification n -> {
                m.put("kind", "notification");
                notification(m, n.value());
            }
            case AuditTimeDatum.OfLogStatus s -> {
                m.put("kind", "log-status");
                m.put("valueText", EventLogCommand.status(s.value()));
            }
            case AuditTimeDatum.OfTimeChange c -> {
                m.put("kind", "time-change");
                m.put("valueText", Values.plain(new BACnetValue.Real(c.value())));
            }
            case AuditTimeDatum.Unknown u -> {
                m.put("kind", "other");
                m.put("valueText", Values.plain(u.value()));
            }
        }
        return m;
    }

    /** The fields of an audit notification, for a record and for a received message. */
    static void notification(Map<String, Object> m, AuditNotification n) {
        long op = n.operation();
        m.put("operation", op >= 0 && op < OPERATIONS.size() ? OPERATIONS.get((int) op) : String.valueOf(op));
        m.put("sourceDevice", Recipients.text(n.sourceDevice()));
        m.put("sourceObject", n.sourceObject().map(Values::object).orElse(null));
        m.put("sourceTime", n.sourceTimestamp().map(Times::timeStamp).orElse(null));
        m.put("sourceComment", n.sourceComment().map(BACnetValue.CharacterString::text).orElse(null));
        m.put("sourceUser", n.sourceUserId().orElse(null));
        m.put("sourceRole", n.sourceUserRole().orElse(null));
        m.put("targetDevice", Recipients.text(n.targetDevice()));
        m.put("targetObject", n.targetObject().map(Values::object).orElse(null));
        m.put("targetProperty", n.targetProperty().map(p -> p.property().name() + (p.arrayIndex().isPresent()
                ? "[" + p.arrayIndex().getAsLong() + "]" : "")).orElse(null));
        m.put("targetTime", n.targetTimestamp().map(Times::timeStamp).orElse(null));
        m.put("targetComment", n.targetComment().map(BACnetValue.CharacterString::text).orElse(null));
        m.put("priority", n.targetPriority().orElse(null));
        m.put("value", n.targetValue().map(Values::json).orElse(null));
        m.put("valueText", n.targetValue().map(Values::plain).orElse(null));
        m.put("currentValue", n.currentValue().map(Values::json).orElse(null));
        m.put("error", n.result().map(e -> e.errorClass().name() + ":" + e.errorCode().name()).orElse(null));
    }
}
