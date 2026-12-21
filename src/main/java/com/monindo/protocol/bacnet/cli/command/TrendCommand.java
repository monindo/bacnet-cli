package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.type.LogDatum;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.LogRecord;
import com.monindo.protocol.bacnet.type.StatusFlags;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet trend}: the records of a Trend Log, read with ReadRange in pages. */
@Command(name = "trend", description = "Read the records of a trend log with ReadRange, in pages: all of them, the "
        + "records of a time range, or the last ones. The CSV output is the input of 'sim --generator replay:FILE'.")
public final class TrendCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/trend/1";
    /** The header of the CSV output. */
    public static final List<String> CSV_HEADER = List.of("time", "kind", "value", "flags");
    /** The most records asked for in one request: the device sends what fits in its answer. */
    static final int PAGE = 1000;
    /** The items of a ReadRange answer on Log_Buffer. */
    static final Datatype<List<LogRecord>> RECORDS = Datatypes.listOf(LogRecord.TYPE);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "TREND-LOG", description = "The trend log: trend-log,1, tl:1 or its name.")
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

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("trend", OUTPUTS);
        int max = limit == null ? Limits.TREND_RECORDS : limit;
        if (max < 1 || max > Limits.MAX_TREND_RECORDS) {
            throw new CliException(ExitCode.USAGE, "--limit: must be 1 to " + Limits.MAX_TREND_RECORDS);
        }
        if (last != null && (last < 1 || last > Limits.MAX_TREND_RECORDS || from != null)) {
            throw new CliException(ExitCode.USAGE, "--last: must be 1 to " + Limits.MAX_TREND_RECORDS
                    + ", without --from");
        }
        if (to != null && from == null) {
            throw new CliException(ExitCode.USAGE, "--to needs --from");
        }
        Optional<LocalDateTime> start = Optional.ofNullable(from).map(t -> time(t, "--from", false));
        Optional<LocalDateTime> end = Optional.ofNullable(to).map(t -> time(t, "--to", true));
        if (start.isPresent() && end.isPresent() && end.get().isBefore(start.get())) {
            throw new CliException(ExitCode.USAGE, "--to is before --from");
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
        if (!o.type().equals(ObjectType.TREND_LOG)) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " is not a trend log");
        }
        int wanted = last == null ? max : Math.min(max, last);
        RangeSpec spec;
        if (start.isPresent()) {
            spec = new RangeSpec.ByTime(Times.date(start.get()), Times.time(start.get()), PAGE);
        } else if (last != null) {
            List<PropertyResult> count = Reads.batch(context, dev, List.of(Reads.ref(o,
                    PropertyIdentifier.RECORD_COUNT)));
            long records = count.get(0).value().filter(v -> v instanceof BACnetValue.Unsigned)
                    .map(v -> ((BACnetValue.Unsigned) v).value()).orElseThrow(() -> new CliException(
                            ExitCode.DEVICE_ERROR, "the device gives no Record_Count for " + Values.object(o)));
            if (records == 0) {
                return write(format, dev, o, List.of(), false, 0);
            }
            spec = new RangeSpec.ByPosition(Math.max(1, records - last + 1), PAGE);
        } else {
            spec = new RangeSpec.ByPosition(1, PAGE);
        }
        List<Row> rows = new ArrayList<>();
        int undecoded = 0;
        boolean truncated = false;
        PropertyReference buffer = PropertyReference.of(PropertyIdentifier.LOG_BUFFER);
        while (true) {
            context.trace("ReadRange " + Values.object(o) + " " + spec);
            ReadRangeResult r = session.await(session.client().readRange(dev, o, buffer, spec));
            boolean past = false;
            List<LogRecord> page;
            try {
                page = RECORDS.decode(new BACnetValue.ValueList(r.itemData()));
            } catch (BACnetProtocolException e) {
                page = List.of();
                undecoded += (int) Math.min(Integer.MAX_VALUE, r.itemCount());
            }
            int taken = 0;
            for (LogRecord rec : page) {
                if (rows.size() >= wanted) {
                    break;
                }
                taken++;
                if (end.isPresent()) {
                    Optional<LocalDateTime> t = Times.local(rec.timestamp().date(), rec.timestamp().time());
                    if (t.isPresent() && t.get().isAfter(end.get())) {
                        past = true;
                        break;
                    }
                }
                rows.add(row(rec));
            }
            long n = r.itemCount();
            if (!past && rows.size() >= wanted && (taken < page.size() || r.moreItems())) {
                truncated = last == null;
                break;
            }
            if (past || !r.moreItems() || n == 0) {
                break;
            }
            OptionalLong seq = r.firstSequenceNumber();
            if (seq.isPresent()) {
                spec = new RangeSpec.BySequenceNumber((seq.getAsLong() + n) & 0xFFFF_FFFFL, PAGE);
            } else if (spec instanceof RangeSpec.ByPosition p) {
                spec = new RangeSpec.ByPosition(p.referenceIndex() + n, PAGE);
            } else {
                context.note("note: the device gave no sequence number with the records; the read stops after the "
                        + "first answer");
                truncated = true;
                break;
            }
        }
        if (undecoded > 0) {
            context.note("warning: " + undecoded + " records do not decode as log records and are left out");
        }
        if (truncated) {
            context.note("note: the read stopped at --limit " + max + " records");
        }
        return write(format, dev, o, rows, truncated, undecoded);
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
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("object", Values.object(o));
            doc.put("count", rows.size());
            doc.put("records", list);
            doc.put("truncated", truncated ? Map.of("limit", limit == null ? Integer.valueOf(Limits.TREND_RECORDS) : limit) : null);
            doc.put("undecoded", undecoded);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("TIME", "VALUE", "FLAGS");
            for (Row r : rows) {
                t.row(r.time(), r.kind().equals("value") ? r.value() : r.kind() + ": " + r.value(),
                        String.join(" ", r.flags()));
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
            case LogDatum.OfLogStatus v -> new Row(time, "log-status", status(v), null, flags);
            case LogDatum.OfFailure v -> new Row(time, "failure", Reads.errorText(v.value()),
                    Reads.error(v.value()), flags);
            case LogDatum.OfTimeChange v -> new Row(time, "time-change", Values.plain(new BACnetValue.Real(v.value())),
                    Values.json(new BACnetValue.Real(v.value())), flags);
            case LogDatum.OfAnyValue v -> new Row(time, "value", Values.plain(v.value()), Values.json(v.value()), flags);
            case LogDatum.Unknown v -> new Row(time, "other", Values.plain(v.value()), Values.json(v.value()), flags);
        };
    }

    private static String status(LogDatum.OfLogStatus v) {
        List<String> on = new ArrayList<>();
        if (v.value().logDisabled()) {
            on.add("log-disabled");
        }
        if (v.value().bufferPurged()) {
            on.add("buffer-purged");
        }
        if (v.value().logInterrupted()) {
            on.add("log-interrupted");
        }
        return String.join(" ", on);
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

    /** A time of the command line: a date (the start or the end of the day), or a date and a time. */
    static LocalDateTime time(String text, String option, boolean endOfDay) {
        try {
            if (text.length() == 10) {
                LocalDate d = LocalDate.parse(text);
                return endOfDay ? d.atTime(23, 59, 59, 990_000_000) : d.atStartOfDay();
            }
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException e) {
            throw new CliException(ExitCode.USAGE, option + ": expected a date (2026-12-21) or a date and a time "
                    + "(2026-12-21T08:00)");
        }
    }
}
