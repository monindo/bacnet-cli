package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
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
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.LogData;
import com.monindo.protocol.bacnet.type.LogDatum;
import com.monindo.protocol.bacnet.type.LogMultipleDatum;
import com.monindo.protocol.bacnet.type.LogMultipleRecord;
import com.monindo.protocol.bacnet.type.LogRecord;
import com.monindo.protocol.bacnet.type.StatusFlags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet trend}: the records of a Trend Log or a Trend Log Multiple, read with ReadRange in pages. */
@Command(name = "trend", description = "Read the records of a trend log with ReadRange, in pages: all of them, the "
        + "records of a time range, or the last ones. A trend log multiple has one value for each member; --member gives "
        + "the values of one member. The CSV output of one value is the input of 'sim --generator replay:FILE'.")
public final class TrendCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/trend/1";
    /** The header of the CSV output. */
    public static final List<String> CSV_HEADER = List.of("time", "kind", "value", "flags");
    /** The items of a ReadRange answer on Log_Buffer. */
    static final Datatype<List<LogRecord>> RECORDS = Datatypes.listOf(LogRecord.TYPE);

    /** The items of a ReadRange answer on the Log_Buffer of a Trend Log Multiple. */
    static final Datatype<List<LogMultipleRecord>> MULTIPLE = Datatypes.listOf(LogMultipleRecord.TYPE);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "TREND-LOG", description = "The trend log, or the trend log multiple: trend-log,1, "
            + "tl:1, trend-log-multiple,1, tlm:1 or its name.")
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

    @Option(names = "--member", paramLabel = "N",
            description = "Of a trend log multiple: only the values of member N, 1 for the first one.")
    private Integer member;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public TrendCommand(Context context) {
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
     * One record of a trend log.
     *
     * @param time the time stamp: ISO 8601, local time of the device
     * @param kind {@code value}, {@code log-status}, {@code failure}, {@code time-change}, {@code null} or
     *        {@code other}
     * @param value the value, as text
     * @param json the JSON form of the value, or {@code null}
     * @param flags the status flags that are set, if the record has them
     */
    record Row(String time, String kind, String value, Object json, List<String> flags) {
    }

    /**
     * One record of a trend log multiple.
     *
     * @param time the time stamp: ISO 8601, local time of the device
     * @param kind {@code values}, {@code log-status}, {@code time-change} or {@code other}
     * @param value the text of a record that has no values
     * @param entries one row for each member, without time and flags
     */
    record MultipleRow(String time, String kind, String value, List<Row> entries) {
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("trend", OUTPUTS);
        LogReader.Selection selection = LogReader.selection(from, to, last, limit);
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
        if (o.type().equals(ObjectType.EVENT_LOG)) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " is an event log: read it with bacnet event-log");
        }
        if (o.type().equals(ObjectType.TREND_LOG_MULTIPLE)) {
            return multiple(format, dev, o, selection);
        }
        if (!o.type().equals(ObjectType.TREND_LOG)) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " is not a trend log");
        }
        if (member != null) {
            throw new CliException(ExitCode.USAGE, "--member: " + Values.object(o) + " has one value in a record; it is "
                    + "for a trend log multiple");
        }
        LogReader.Page<LogRecord> log = LogReader.read(context, dev, o, selection, RECORDS, LogRecord::timestamp);
        return write(format, dev, o, log.records().stream().map(TrendCommand::row).toList(), log.truncated(),
                log.undecoded());
    }

    private int multiple(OutputFormat format, DeviceIdentifier dev, ObjectIdentifier o,
            LogReader.Selection selection) throws BACnetException, InterruptedException {
        List<String> members = members(dev, o);
        if (member != null && (member < 1 || !members.isEmpty() && member > members.size())) {
            throw new CliException(ExitCode.USAGE, "--member: " + Values.object(o) + " has "
                    + (members.isEmpty() ? "members from 1 on" : "members 1 to " + members.size()));
        }
        LogReader.Page<LogMultipleRecord> log = LogReader.read(context, dev, o, selection, MULTIPLE,
                LogMultipleRecord::timestamp);
        List<MultipleRow> rows = log.records().stream().map(TrendCommand::row).toList();
        if (member != null) {
            return write(format, dev, o, rows.stream().map(r -> ofMember(r, member)).toList(), log.truncated(),
                    log.undecoded());
        }
        int columns = Math.max(members.size(), rows.stream().mapToInt(r -> r.entries().size()).max().orElse(0));
        List<String> names = new ArrayList<>(members);
        while (names.size() < columns) {
            names.add("member " + (names.size() + 1));
        }
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (MultipleRow r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("time", r.time());
                m.put("kind", r.kind());
                m.put("value", r.kind().equals("values") ? null : r.value());
                m.put("values", r.entries().stream().map(e -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("kind", e.kind());
                    entry.put("value", e.json());
                    return entry;
                }).toList());
                list.add(m);
            }
            Map<String, Object> doc = document(dev, o, list, log.truncated(), log.undecoded());
            doc.put("members", names);
            context.println(Json.write(doc, true));
        } else if (format == OutputFormat.CSV) {
            context.print(Csv.line(cells("time", "kind", names)));
            for (MultipleRow r : rows) {
                context.print(Csv.line(cells(r.time(), r.kind(), texts(r, columns))));
            }
        } else {
            List<String> head = new ArrayList<>(List.of("TIME"));
            head.addAll(names);
            if (columns == 0) {
                head.add("VALUE");
            }
            Table t = new Table(head.toArray(String[]::new));
            for (MultipleRow r : rows) {
                List<String> cells = new ArrayList<>(List.of(r.time()));
                cells.addAll(texts(r, Math.max(columns, 1)));
                t.row(cells.toArray());
            }
            context.print(t.render());
        }
        return log.truncated() || log.undecoded() > 0 ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }

    /** The names of the members, from Log_DeviceObjectProperty; none when the device does not give them. */
    private List<String> members(DeviceIdentifier dev, ObjectIdentifier o) throws BACnetException,
            InterruptedException {
        PropertyResult r = Reads.batch(context, dev, List.of(Reads.ref(o,
                PropertyIdentifier.LOG_DEVICE_OBJECT_PROPERTY))).get(0);
        try {
            return r.value().isEmpty() ? List.of()
                    : Datatypes.listOf(DeviceObjectPropertyReference.TYPE).decode(r.value().get()).stream()
                    .map(m -> name(m, dev)).toList();
        } catch (BACnetProtocolException e) {
            return List.of();
        }
    }

    private static String name(DeviceObjectPropertyReference m, DeviceIdentifier dev) {
        return m.deviceIdentifier().filter(d -> d.instance() != dev.instance()).map(d -> Values.object(d) + " ")
                .orElse("") + Values.object(m.objectIdentifier())
                + (m.propertyIdentifier().equals(PropertyIdentifier.PRESENT_VALUE) ? ""
                        : " " + m.propertyIdentifier().name())
                + m.propertyArrayIndex().map(i -> "[" + i + "]").orElse("");
    }

    private static List<String> cells(String time, String kind, List<String> more) {
        List<String> out = new ArrayList<>(List.of(time, kind));
        out.addAll(more);
        return out;
    }

    /** The texts of a record, one for each column. */
    private static List<String> texts(MultipleRow r, int columns) {
        List<String> out = new ArrayList<>();
        for (Row e : r.entries()) {
            out.add(text(e));
        }
        if (!r.kind().equals("values") && columns > 0) {
            out.add(r.kind() + ": " + r.value());
        }
        while (out.size() < columns) {
            out.add("");
        }
        return out;
    }

    private static String text(Row r) {
        return r.kind().equals("value") ? r.value() : r.kind() + ": " + r.value();
    }

    /** A record as one of a trend log that logs this member only. */
    private static Row ofMember(MultipleRow r, int member) {
        if (!r.kind().equals("values")) {
            return new Row(r.time(), r.kind(), r.value(), null, List.of());
        }
        if (member > r.entries().size()) {
            return new Row(r.time(), "other", "", null, List.of()); // made when the log had fewer members
        }
        Row e = r.entries().get(member - 1);
        return new Row(r.time(), e.kind(), e.value(), e.json(), List.of());
    }

    private Map<String, Object> document(DeviceIdentifier dev, ObjectIdentifier o, List<Object> records,
            boolean truncated, int undecoded) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        doc.put("device", dev.instance());
        doc.put("object", Values.object(o));
        doc.put("count", records.size());
        doc.put("records", records);
        doc.put("truncated", truncated ? Map.of("limit", limit == null ? Integer.valueOf(Limits.TREND_RECORDS) : limit)
                : null);
        doc.put("undecoded", undecoded);
        return doc;
    }

    private int write(OutputFormat format, DeviceIdentifier dev, ObjectIdentifier o, List<Row> rows,
            boolean truncated, int undecoded) {
        if (format == OutputFormat.CSV) {
            context.print(Csv.line(CSV_HEADER));
            for (Row r : rows) {
                context.print(Csv.line(List.of(r.time(), r.kind(), r.value(), String.join(" ", r.flags()))));
            }
        } else if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (Row r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("time", r.time());
                m.put("kind", r.kind());
                m.put("value", r.json());
                m.put("flags", r.flags());
                list.add(m);
            }
            Map<String, Object> doc = document(dev, o, list, truncated, undecoded);
            if (member != null) {
                doc.put("member", member);
            }
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("TIME", "VALUE", "FLAGS");
            for (Row r : rows) {
                t.row(r.time(), text(r), String.join(" ", r.flags()));
            }
            context.print(t.render());
        }
        return truncated || undecoded > 0 ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }

    /** One record as a row: its time, its kind, its value and its flags. */
    static Row row(LogRecord rec) {
        String time = Times.dateTime(rec.timestamp().date(), rec.timestamp().time());
        List<String> flags = rec.statusFlags().map(TrendCommand::flags).orElse(List.of());
        return switch (rec.logDatum()) {
            case LogDatum.OfRealValue v -> new Row(time, "value", Values.plain(new BACnetValue.Real(v.value())),
                    Values.json(new BACnetValue.Real(v.value())), flags);
            case LogDatum.OfBooleanValue v -> new Row(time, "value", Boolean.toString(v.value()),
                    Values.json(new BACnetValue.Bool(v.value())), flags);
            case LogDatum.OfEnumeratedValue v -> new Row(time, "value", Long.toUnsignedString(v.value()),
                    Values.json(new BACnetValue.Enumerated(v.value())), flags);
            case LogDatum.OfUnsignedValue v -> new Row(time, "value", Long.toUnsignedString(v.value()),
                    Values.json(new BACnetValue.Unsigned(v.value())), flags);
            case LogDatum.OfIntegerValue v -> new Row(time, "value", Long.toString(v.value()),
                    Values.json(new BACnetValue.Signed(v.value())), flags);
            case LogDatum.OfBitstringValue v -> new Row(time, "value", Values.plain(v.value()),
                    Values.json(v.value()), flags);
            case LogDatum.OfNullValue v -> new Row(time, "null", "", null, flags);
            case LogDatum.OfLogStatus v -> new Row(time, "log-status", EventLogCommand.status(v.value()), null, flags);
            case LogDatum.OfFailure v -> new Row(time, "failure", Reads.errorText(v.value()),
                    Reads.error(v.value()), flags);
            case LogDatum.OfTimeChange v -> new Row(time, "time-change", Values.plain(new BACnetValue.Real(v.value())),
                    Values.json(new BACnetValue.Real(v.value())), flags);
            case LogDatum.OfAnyValue v -> new Row(time, "value", Values.plain(v.value()), Values.json(v.value()), flags);
            case LogDatum.Unknown v -> new Row(time, "other", Values.plain(v.value()), Values.json(v.value()), flags);
        };
    }

    /** One record of a trend log multiple. */
    static MultipleRow row(LogMultipleRecord rec) {
        String time = Times.dateTime(rec.timestamp().date(), rec.timestamp().time());
        return switch (rec.logData()) {
            case LogData.OfLogData d -> new MultipleRow(time, "values", "", d.values().stream()
                    .map(TrendCommand::entry).toList());
            case LogData.OfLogStatus s -> new MultipleRow(time, "log-status", EventLogCommand.status(s.value()),
                    List.of());
            case LogData.OfTimeChange c -> new MultipleRow(time, "time-change",
                    Values.plain(new BACnetValue.Real(c.value())), List.of());
            case LogData.Unknown u -> new MultipleRow(time, "other", Values.plain(u.value()), List.of());
        };
    }

    private static Row entry(LogMultipleDatum datum) {
        return switch (datum) {
            case LogMultipleDatum.OfRealValue v -> value(new BACnetValue.Real(v.value()));
            case LogMultipleDatum.OfBooleanValue v -> value(new BACnetValue.Bool(v.value()));
            case LogMultipleDatum.OfEnumeratedValue v -> value(new BACnetValue.Enumerated(v.value()));
            case LogMultipleDatum.OfUnsignedValue v -> value(new BACnetValue.Unsigned(v.value()));
            case LogMultipleDatum.OfIntegerValue v -> value(new BACnetValue.Signed(v.value()));
            case LogMultipleDatum.OfBitstringValue v -> value(v.value());
            case LogMultipleDatum.OfAnyValue v -> value(v.value());
            case LogMultipleDatum.OfNullValue v -> new Row("", "null", "", null, List.of());
            case LogMultipleDatum.OfFailure v -> new Row("", "failure", Reads.errorText(v.value()),
                    Reads.error(v.value()), List.of());
            case LogMultipleDatum.Unknown v -> new Row("", "other", Values.plain(v.value()), Values.json(v.value()),
                    List.of());
        };
    }

    private static Row value(BACnetValue v) {
        return new Row("", "value", v instanceof BACnetValue.Bool b ? Boolean.toString(b.value()) : Values.plain(v),
                Values.json(v), List.of());
    }

    /** The names of the status flags that are set. */
    static List<String> flags(StatusFlags f) {
        List<String> on = new ArrayList<>();
        if (f.inAlarm()) {
            on.add("in-alarm");
        }
        if (f.fault()) {
            on.add("fault");
        }
        if (f.overridden()) {
            on.add("overridden");
        }
        if (f.outOfService()) {
            on.add("out-of-service");
        }
        return on;
    }
}
