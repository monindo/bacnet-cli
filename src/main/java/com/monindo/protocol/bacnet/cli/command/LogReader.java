package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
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
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.DateTime;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

/** Reads the Log_Buffer of a log object with ReadRange, in pages. */
final class LogReader {

    /** The records of one request. */
    static final int PAGE = 1000;

    private LogReader() {
    }

    /**
     * Which records to read.
     *
     * @param start the first time, in the local time of the device
     * @param end the last time
     * @param last only the last records, or {@code null}
     * @param max the most records
     */
    record Selection(Optional<LocalDateTime> start, Optional<LocalDateTime> end, Integer last, int max) {
    }

    /**
     * The records read.
     *
     * @param <T> the datatype of a record
     * @param records the records, the oldest first
     * @param truncated whether the read stopped at the limit
     * @param undecoded the records that do not decode
     */
    record Page<T>(List<T> records, boolean truncated, int undecoded) {
    }

    /**
     * Checks the options {@code --from}, {@code --to}, {@code --last} and {@code --limit}; each can be {@code null}.
     *
     * @throws CliException with {@link ExitCode#USAGE} for a value out of range or options that do not go together
     */
    static Selection selection(String from, String to, Integer last, Integer limit) {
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
        return new Selection(start, end, last, max);
    }

    /**
     * Reads the records, page after page.
     *
     * @param <T> the datatype of a record
     * @param context the run
     * @param dev the device
     * @param o the log object
     * @param selection which records
     * @param type the datatype of a list of records
     * @param time the time stamp of a record
     * @return the records
     * @throws BACnetException the failure of a request
     * @throws InterruptedException if the thread is interrupted
     */
    static <T> Page<T> read(Context context, DeviceIdentifier dev, ObjectIdentifier o, Selection selection,
            Datatype<List<T>> type, Function<T, DateTime> time) throws BACnetException, InterruptedException {
        Session session = context.session();
        Optional<LocalDateTime> start = selection.start();
        Optional<LocalDateTime> end = selection.end();
        Integer last = selection.last();
        int max = selection.max();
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
                return new Page<>(List.of(), false, 0);
            }
            spec = new RangeSpec.ByPosition(Math.max(1, records - last + 1), PAGE);
        } else {
            spec = new RangeSpec.ByPosition(1, PAGE);
        }
        List<T> rows = new ArrayList<>();
        int undecoded = 0;
        boolean truncated = false;
        PropertyReference buffer = PropertyReference.of(PropertyIdentifier.LOG_BUFFER);
        while (true) {
            context.trace("ReadRange " + Values.object(o) + " " + spec);
            ReadRangeResult r = session.await(session.client().readRange(dev, o, buffer, spec));
            boolean past = false;
            List<T> page;
            try {
                page = type.decode(new BACnetValue.ValueList(r.itemData()));
            } catch (BACnetProtocolException e) {
                page = List.of();
                undecoded += (int) Math.min(Integer.MAX_VALUE, r.itemCount());
            }
            int taken = 0;
            for (T rec : page) {
                if (rows.size() >= wanted) {
                    break;
                }
                taken++;
                if (end.isPresent()) {
                    Optional<LocalDateTime> t = Times.local(time.apply(rec).date(), time.apply(rec).time());
                    if (t.isPresent() && t.get().isAfter(end.get())) {
                        past = true;
                        break;
                    }
                }
                rows.add(rec);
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
        return new Page<>(rows, truncated, undecoded);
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
