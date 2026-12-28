package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.EventLogDatum;
import com.monindo.protocol.bacnet.type.EventLogRecord;
import com.monindo.protocol.bacnet.type.EventNotificationRequest;
import com.monindo.protocol.bacnet.type.LogStatus;
import com.monindo.protocol.bacnet.type.NotificationParameters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet event-log}: the records of an event log, from its Log_Buffer. */
@Command(name = "event-log", description = "Read the records of an event log with ReadRange, in pages: the event "
        + "notifications that the device sent or received. All of them, the last ones, or a time range. It changes "
        + "nothing.")
public final class EventLogCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/event-log/1";

    private static final List<String> CSV_HEADER = List.of("time", "kind", "device", "object", "notifyType",
            "eventType", "fromState", "toState", "priority", "notificationClass", "message");
    static final Datatype<List<EventLogRecord>> RECORDS = Datatypes.listOf(EventLogRecord.TYPE);
    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "EVENT-LOG", description = "The event log: event-log,1, el:1 or its name.")
    private String object;

    @Option(names = "--from", paramLabel = "TIME",
            description = "The first time, in the local time of the device: 2026-12-21 or 2026-12-21T08:00.")
    private String from;

    @Option(names = "--to", paramLabel = "TIME",
            description = "With --from: the last time, in the local time of the device.")
    private String to;

    @Option(names = "--last", paramLabel = "N", description = "Read only the last N records, 1 to 10000000.")
    private Integer last;

    @Option(names = "--limit", paramLabel = "N",
            description = "The most records to read, 1 to 10000000. Default: 100000.")
    private Integer limit;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EventLogCommand(Context context) {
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
        OutputFormat format = context.format("event-log", OUTPUTS);
        LogReader.Selection selection = LogReader.selection(from, to, last, limit);
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
        if (!o.type().equals(ObjectType.EVENT_LOG)) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " is not an event log");
        }
        LogReader.Page<EventLogRecord> log = LogReader.read(context, dev, o, selection, RECORDS,
                EventLogRecord::timestamp);
        List<Map<String, Object>> rows = log.records().stream().map(EventLogCommand::json).toList();
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("object", Values.object(o));
            doc.put("count", rows.size());
            doc.put("records", rows);
            doc.put("truncated", log.truncated() ? Map.of("limit", selection.max()) : null);
            doc.put("undecoded", log.undecoded());
            context.println(Json.write(doc, true));
        } else if (format == OutputFormat.CSV) {
            context.print(Csv.line(CSV_HEADER));
            for (Map<String, Object> r : rows) {
                context.print(Csv.line(List.of(cell(r, "time"), cell(r, "kind"), cell(r, "device"), cell(r, "object"),
                        cell(r, "notifyType"), cell(r, "eventType"), cell(r, "fromState"), cell(r, "toState"),
                        cell(r, "priority"), cell(r, "notificationClass"),
                        r.get("kind").equals("notification") ? cell(r, "message") : cell(r, "value"))));
            }
        } else {
            Table t = new Table("TIME", "DEVICE", "OBJECT", "TYPE", "EVENT", "STATE", "PRIORITY", "MESSAGE");
            for (Map<String, Object> r : rows) {
                if (r.get("kind").equals("notification")) {
                    String before = cell(r, "fromState");
                    t.row(cell(r, "time"), cell(r, "device"), cell(r, "object"), cell(r, "notifyType"),
                            cell(r, "eventType"), (before.isEmpty() ? "" : before + " -> ") + cell(r, "toState"),
                            cell(r, "priority"), cell(r, "message"));
                } else {
                    t.row(cell(r, "time"), "", "", cell(r, "kind"), "", "", "", cell(r, "value"));
                }
            }
            context.print(t.render());
        }
        return log.truncated() || log.undecoded() > 0 ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }

    private static String cell(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? "" : v.toString();
    }

    /** One record: a notification with its fields, or a record about the log itself with a {@code value}. */
    static Map<String, Object> json(EventLogRecord record) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", Times.dateTime(record.timestamp().date(), record.timestamp().time()));
        switch (record.logDatum()) {
            case EventLogDatum.OfNotification n -> notification(m, n.value());
            case EventLogDatum.OfLogStatus s -> {
                m.put("kind", "log-status");
                m.put("value", status(s.value()));
            }
            case EventLogDatum.OfTimeChange c -> {
                m.put("kind", "time-change");
                m.put("value", Values.plain(new BACnetValue.Real(c.value())));
            }
            case EventLogDatum.Unknown u -> {
                m.put("kind", "other");
                m.put("value", Values.plain(u.value()));
            }
        }
        return m;
    }

    private static void notification(Map<String, Object> m, EventNotificationRequest n) {
        m.put("kind", "notification");
        m.put("device", n.initiatingDeviceIdentifier().instance());
        m.put("object", Values.object(n.eventObjectIdentifier()));
        m.put("notifyType", n.notifyType().name());
        m.put("eventType", n.eventType().name());
        m.put("fromState", n.fromState().map(s -> s.name()).orElse(null));
        m.put("toState", n.toState().name());
        m.put("eventTime", Times.timeStamp(n.timeStamp()));
        m.put("notificationClass", n.notificationClass());
        m.put("priority", n.priority());
        m.put("processId", n.processIdentifier());
        m.put("ackRequired", n.ackRequired().orElse(null));
        m.put("message", n.messageText().map(BACnetValue.CharacterString::text).orElse(null));
        m.put("eventValues", n.eventValues().map(NotificationParameters.TYPE::encode)
                .map(v -> v instanceof BACnetValue.ValueList l ? l.values() : List.of(v)).orElse(List.of()).stream()
                .map(Values::json).toList());
    }

    /** The conditions of a log status, as {@code trend} names them. */
    static String status(LogStatus s) {
        List<String> on = new ArrayList<>();
        if (s.logDisabled()) {
            on.add("log-disabled");
        }
        if (s.bufferPurged()) {
            on.add("buffer-purged");
        }
        if (s.logInterrupted()) {
            on.add("log-interrupted");
        }
        return String.join(" ", on);
    }
}
