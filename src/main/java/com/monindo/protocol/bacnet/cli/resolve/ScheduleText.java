package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.DateRange;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import com.monindo.protocol.bacnet.type.SpecialEventPeriod;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text form of a schedule, in YAML: what {@code schedule show} writes, and what {@code schedule set} and the file
 * of {@code serve} read. Each entry of
 * a day is {@code "HH:MM[:SS[.hh]] VALUE"}; the value type of the file says how to read a number.
 */
public final class ScheduleText {

    /** The days of the week, in the order of Weekly_Schedule. */
    public static final List<String> DAYS = List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday",
            "sunday");
    /** The value types of a file. */
    public static final List<String> TYPES = List.of("real", "double", "unsigned", "signed", "enumerated", "boolean", "text",
            "null");

    private static final Pattern TIME = Pattern.compile("([0-9]{1,2}):([0-9][0-9])(?::([0-9][0-9]))?"
            + "(?:\\.([0-9][0-9]))?");
    private static final Pattern DATE = Pattern.compile("(\\*{1,4}|[0-9]{4})-(\\*{1,2}|[0-9]{1,2})-(\\*{1,2}|[0-9]{1,2})"
            + "(?:\\s+dow=([1-7]))?");
    private static final Pattern WEEK_N_DAY = Pattern.compile("(\\*|[0-9]{1,2}),(\\*|[0-9]),(\\*|[1-7])");

    private ScheduleText() {
    }

    /**
     * What a file gives.
     *
     * @param valueType the value type: one of {@link #TYPES}
     * @param weekly the seven days, if the file has {@code weekly}
     * @param exceptions the exceptions, if the file has {@code exceptions}
     */
    public record Parsed(String valueType, Optional<List<DailySchedule>> weekly, Optional<List<SpecialEvent>> exceptions) {
    }

    /**
     * The value type of a value.
     *
     * @param v the value
     * @return one of {@link #TYPES}, or empty for another datatype and for NULL
     */
    public static Optional<String> typeOf(BACnetValue v) {
        return Optional.ofNullable(switch (v) {
            case BACnetValue.Real r -> "real";
            case BACnetValue.DoubleValue d -> "double";
            case BACnetValue.Unsigned u -> "unsigned";
            case BACnetValue.Signed s -> "signed";
            case BACnetValue.Enumerated e -> "enumerated";
            case BACnetValue.Bool b -> "boolean";
            case BACnetValue.CharacterString c -> "text";
            default -> null;
        });
    }

    /**
     * Writes a schedule as text.
     *
     * @param header comment lines, without {@code #}
     * @param valueType the value type
     * @param weekly the weekly schedule, if the device has one
     * @param exceptions the exception schedule, if the device has one
     * @return the YAML text
     */
    public static String write(List<String> header, String valueType, Optional<List<DailySchedule>> weekly,
            Optional<List<SpecialEvent>> exceptions) {
        StringBuilder sb = new StringBuilder();
        for (String h : header) {
            sb.append("# ").append(h).append('\n');
        }
        sb.append("value-type: ").append(valueType).append('\n');
        if (weekly.isPresent()) {
            sb.append("weekly:\n");
            for (int i = 0; i < DAYS.size(); i++) {
                List<TimeValue> day = i < weekly.get().size() ? weekly.get().get(i).daySchedule() : List.of();
                sb.append("  ").append(DAYS.get(i)).append(": ").append(entries(day)).append('\n');
            }
        }
        if (exceptions.isPresent()) {
            sb.append("exceptions:");
            if (exceptions.get().isEmpty()) {
                sb.append(" []");
            }
            sb.append('\n');
            for (SpecialEvent e : exceptions.get()) {
                sb.append("  - ").append(period(e.period())).append('\n');
                sb.append("    priority: ").append(e.eventPriority()).append('\n');
                sb.append("    times: ").append(entries(e.listOfTimeValues())).append('\n');
            }
        }
        return sb.toString();
    }

    private static String entries(List<TimeValue> list) {
        List<String> out = new ArrayList<>();
        for (TimeValue tv : list) {
            out.add(quote(time(tv.time()) + " " + value(tv.value())));
        }
        return "[" + String.join(", ", out) + "]";
    }

    private static String time(BACnetValue.Time t) {
        boolean minutes = t.hour() >= 0 && t.minute() >= 0 && t.second() == 0 && t.hundredths() == 0;
        return minutes ? String.format(java.util.Locale.ROOT, "%02d:%02d", t.hour(), t.minute()) : Times.time(t);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /**
     * A value as the text form writes it.
     *
     * @param v the value
     * @return the text
     */
    public static String value(BACnetValue v) {
        return switch (v) {
            case BACnetValue.Null n -> "null";
            case BACnetValue.Enumerated e when e.value() == 0 -> "inactive";
            case BACnetValue.Enumerated e when e.value() == 1 -> "active";
            case BACnetValue.CharacterString c -> "'" + c.text().replace("'", "''") + "'";
            default -> Values.plain(v);
        };
    }

    private static String period(SpecialEventPeriod p) {
        return switch (p) {
            case SpecialEventPeriod.OfCalendarReference r -> "calendar: " + Values.object(r.value());
            case SpecialEventPeriod.OfCalendarEntry c -> switch (c.value()) {
                case CalendarEntry.OfDate d -> "date: " + quote(date(d.value()));
                case CalendarEntry.OfDateRange r -> "from: " + quote(date(r.value().startDate())) + "\n    to: "
                        + quote(date(r.value().endDate()));
                case CalendarEntry.OfWeekNDay w -> "week-n-day: " + quote(weekNDay(w.value().octets()));
                case CalendarEntry.Unknown u -> "unknown: " + quote(Values.plain(u.value()));
            };
            case SpecialEventPeriod.Unknown u -> "unknown: " + quote(Values.plain(u.value()));
        };
    }

    private static String date(BACnetValue.Date d) {
        String s = Times.date(d);
        boolean derived = d.year() >= 0 && d.month() >= 1 && d.month() <= 12 && d.day() >= 1 && d.day() <= 31;
        return d.dayOfWeek() >= 1 && !derived ? s + " dow=" + d.dayOfWeek() : s;
    }

    private static String weekNDay(byte[] o) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            int v = i < o.length ? o[i] & 0xFF : 0xFF;
            sb.append(i > 0 ? "," : "").append(v == 0xFF ? "*" : Integer.toString(v));
        }
        return sb.toString();
    }

    /**
     * Reads a file.
     *
     * @param m the YAML document
     * @return what it gives
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static Parsed read(Yaml.YamlMap m) {
        String type = m.text("value-type").map(Ascii::lower).orElseThrow(() -> m.error("value-type is missing: one "
                + "of " + String.join(", ", TYPES)));
        if (!TYPES.contains(type)) {
            throw m.error("value-type: one of " + String.join(", ", TYPES));
        }
        Parsed parsed = parts(m, type);
        m.noOtherKeys();
        if (parsed.weekly().isEmpty() && parsed.exceptions().isEmpty()) {
            throw m.error("the file gives neither weekly nor exceptions");
        }
        return parsed;
    }

    /**
     * Reads {@code weekly} and {@code exceptions} of a map that can have other keys.
     *
     * @param m the map
     * @param type the value type: one of {@link #TYPES}
     * @return what it gives
     * @throws CliException with {@link ExitCode#USAGE} for a value that is not valid
     */
    public static Parsed parts(Yaml.YamlMap m, String type) {
        Optional<List<DailySchedule>> weekly = m.map("weekly").map(w -> {
            List<DailySchedule> days = new ArrayList<>();
            for (String day : DAYS) {
                List<TimeValue> list = new ArrayList<>();
                for (Yaml.YamlValue v : w.list(day)) {
                    list.add(entry(v, type));
                }
                days.add(new DailySchedule(list));
            }
            w.noOtherKeys();
            return days;
        });
        Optional<List<SpecialEvent>> exceptions = Optional.empty();
        if (m.has("exceptions")) {
            List<SpecialEvent> list = new ArrayList<>();
            for (Yaml.YamlValue v : m.list("exceptions")) {
                list.add(exception(v.map(), type));
            }
            exceptions = Optional.of(list);
        }
        return new Parsed(type, weekly, exceptions);
    }

    private static SpecialEvent exception(Yaml.YamlMap e, String type) {
        SpecialEventPeriod period;
        if (e.has("calendar")) {
            ObjectIdentifier id = ObjectNames.identifier(e.text("calendar").orElseThrow());
            if (!id.type().equals(ObjectType.CALENDAR)) {
                throw e.error("calendar: expected a Calendar object, such as calendar,1");
            }
            period = new SpecialEventPeriod.OfCalendarReference(id);
        } else {
            period = new SpecialEventPeriod.OfCalendarEntry(calendarEntry(e).orElseThrow(() -> e.error("an exception "
                    + "needs date, from and to, week-n-day, or calendar")));
        }
        int priority = e.integer("priority", 1, 16).orElseThrow(() -> e.error("priority is missing: 1 to 16"));
        List<TimeValue> times = new ArrayList<>();
        for (Yaml.YamlValue v : e.list("times")) {
            times.add(entry(v, type));
        }
        e.noOtherKeys();
        return new SpecialEvent(period, times, priority);
    }

    /**
     * The calendar entry of a map: {@code date}, {@code from} and {@code to}, or {@code week-n-day}.
     *
     * @param e the map
     * @return the entry, or empty when the map has none of these keys
     * @throws CliException with {@link ExitCode#USAGE} for a value that is not valid
     */
    public static Optional<CalendarEntry> calendarEntry(Yaml.YamlMap e) {
        if (e.has("date")) {
            return Optional.of(new CalendarEntry.OfDate(date(e.value("date").orElseThrow())));
        }
        if (e.has("from")) {
            Yaml.YamlValue to = e.value("to").orElseThrow(() -> e.error("from needs to"));
            return Optional.of(new CalendarEntry.OfDateRange(new DateRange(date(e.value("from").orElseThrow()),
                    date(to))));
        }
        if (e.has("week-n-day")) {
            Yaml.YamlValue w = e.value("week-n-day").orElseThrow();
            Matcher mm = WEEK_N_DAY.matcher(w.text().strip());
            if (!mm.matches()) {
                throw w.error("week-n-day: expected MONTH,WEEK,DAY with * for any: 12,*,7");
            }
            byte[] o = new byte[3];
            for (int i = 0; i < 3; i++) {
                String part = mm.group(i + 1);
                o[i] = (byte) (part.equals("*") ? 0xFF : Integer.parseInt(part));
            }
            return Optional.of(new CalendarEntry.OfWeekNDay(new BACnetValue.OctetString(o)));
        }
        return Optional.empty();
    }

    /**
     * A date, with {@code *} for a field that matches any value.
     *
     * @param v the text of the file
     * @return the date
     * @throws CliException with {@link ExitCode#USAGE} for a text that is not a date
     */
    public static BACnetValue.Date date(Yaml.YamlValue v) {
        Matcher m = DATE.matcher(v.text().strip());
        if (!m.matches()) {
            throw v.error("expected a date YYYY-MM-DD, with * for any field: ****-12-25");
        }
        int year = field(m.group(1));
        int month = field(m.group(2));
        int day = field(m.group(3));
        int dow = m.group(4) == null ? BACnetValue.Date.UNSPECIFIED : Integer.parseInt(m.group(4));
        try {
            if (year >= 0 && month >= 1 && month <= 12 && day >= 1 && day <= 31 && m.group(4) == null) {
                dow = LocalDate.of(year, month, day).getDayOfWeek().getValue();
            }
            return new BACnetValue.Date(year, month, day, dow);
        } catch (DateTimeException | IllegalArgumentException e) {
            throw v.error("not a date: " + v.text().strip());
        }
    }

    private static int field(String s) {
        return s.startsWith("*") ? BACnetValue.Date.UNSPECIFIED : Integer.parseInt(s);
    }

    private static TimeValue entry(Yaml.YamlValue v, String type) {
        String text = v.text().strip();
        int space = 0;
        while (space < text.length() && !Character.isWhitespace(text.charAt(space))) {
            space++;
        }
        Matcher m = TIME.matcher(text.substring(0, space));
        String value = text.substring(space).strip();
        if (!m.matches() || value.isEmpty() || m.group(4) != null && m.group(3) == null) {
            throw v.error("expected \"HH:MM VALUE\", such as \"07:30 21.5\"");
        }
        BACnetValue.Time time;
        try {
            time = new BACnetValue.Time(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    m.group(3) == null ? 0 : Integer.parseInt(m.group(3)),
                    m.group(4) == null ? 0 : Integer.parseInt(m.group(4)));
        } catch (IllegalArgumentException e) {
            throw v.error("not a time: " + m.group(1) + ":" + m.group(2));
        }
        return new TimeValue(time, parse(v, value, type));
    }

    /**
     * A value of a schedule.
     *
     * @param where the place of the text, for the messages
     * @param text the text
     * @param type the value type: one of {@link #TYPES}
     * @return the value; NULL for {@code null}
     * @throws CliException with {@link ExitCode#USAGE} for a text that is not a value of this type
     */
    public static BACnetValue parse(Yaml.YamlValue where, String text, String type) {
        if (Ascii.equalsIgnoreCase(text, "null")) {
            return BACnetValue.Null.INSTANCE;
        }
        try {
            return switch (type) {
                case "real" -> new BACnetValue.Real(Float.parseFloat(number(text)));
                case "double" -> new BACnetValue.DoubleValue(Double.parseDouble(number(text)));
                case "unsigned" -> new BACnetValue.Unsigned(Long.parseUnsignedLong(text));
                case "signed" -> new BACnetValue.Signed(Long.parseLong(text));
                case "enumerated" -> new BACnetValue.Enumerated(Ascii.equalsIgnoreCase(text, "active") ? 1
                        : Ascii.equalsIgnoreCase(text, "inactive") ? 0 : Long.parseUnsignedLong(text));
                case "boolean" -> {
                    if (!Ascii.equalsIgnoreCase(text, "true") && !Ascii.equalsIgnoreCase(text, "false")) {
                        throw where.error("expected true, false or null");
                    }
                    yield new BACnetValue.Bool(Ascii.equalsIgnoreCase(text, "true"));
                }
                case "text" -> {
                    if (text.length() < 2 || !text.startsWith("'") || !text.endsWith("'")) {
                        throw where.error("a text value is in single quotes: '…'");
                    }
                    yield BACnetValue.CharacterString.of(text.substring(1, text.length() - 1).replace("''", "'"));
                }
                default -> throw where.error("value-type null takes only null");
            };
        } catch (NumberFormatException e) {
            throw where.error("not a " + type + " value: " + text);
        }
    }

    private static String number(String text) {
        if (!ValueParser.decimal(text)) {
            throw new NumberFormatException(text);
        }
        return text;
    }
}
