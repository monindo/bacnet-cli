package com.monindo.protocol.bacnet.cli.output;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.TimeStamp;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

/** BACnet dates, times and time stamps as text: ISO 8601, with {@code *} for a field that the device leaves open. */
public final class Times {

    private Times() {
    }

    /**
     * A date and a time as one text: {@code 2026-12-21T10:15:00}, with {@code .hh} when the hundredths are not 0.
     *
     * @param d the date
     * @param t the time
     * @return the text
     */
    public static String dateTime(BACnetValue.Date d, BACnetValue.Time t) {
        return date(d) + "T" + time(t);
    }

    /** A date: {@code 2026-12-21}, {@code *} for each field that is open. */
    public static String date(BACnetValue.Date d) {
        return part(d.year(), 4) + "-" + part(d.month(), 2) + "-" + part(d.day(), 2);
    }

    /** A time: {@code 10:15:00}, with {@code .hh} when the hundredths are not 0. */
    public static String time(BACnetValue.Time t) {
        String s = part(t.hour(), 2) + ":" + part(t.minute(), 2) + ":" + part(t.second(), 2);
        return t.hundredths() > 0 ? s + "." + part(t.hundredths(), 2) : s;
    }

    /**
     * A date and a time as a local date and time, when no field is open and the date exists.
     *
     * @param d the date
     * @param t the time
     * @return the local date and time, or empty
     */
    public static Optional<LocalDateTime> local(BACnetValue.Date d, BACnetValue.Time t) {
        if (d.year() < 0 || d.month() < 1 || d.month() > 12 || d.day() < 1 || d.day() > 31 || t.hour() < 0
                || t.minute() < 0 || t.second() < 0) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDateTime.of(LocalDate.of(d.year(), d.month(), d.day()),
                    LocalTime.of(t.hour(), t.minute(), t.second(), Math.max(0, t.hundredths()) * 10_000_000)));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    /**
     * A BACnet date and time from a local date and time, with the day of the week.
     *
     * @param ldt the local date and time, year 1900 to 2154
     * @return the date
     */
    public static BACnetValue.Date date(LocalDateTime ldt) {
        return new BACnetValue.Date(ldt.getYear(), ldt.getMonthValue(), ldt.getDayOfMonth(),
                ldt.getDayOfWeek().getValue());
    }

    /**
     * A BACnet time from a local date and time, to the hundredth.
     *
     * @param ldt the local date and time
     * @return the time
     */
    public static BACnetValue.Time time(LocalDateTime ldt) {
        return new BACnetValue.Time(ldt.getHour(), ldt.getMinute(), ldt.getSecond(), ldt.getNano() / 10_000_000);
    }

    /**
     * A time stamp as text: a date and a time, a time ({@code T10:15:00}), or a sequence number ({@code #42}).
     *
     * @param ts the time stamp
     * @return the text, or {@code null} when every field is open (no event yet)
     */
    public static String timeStamp(TimeStamp ts) {
        return switch (ts) {
            case TimeStamp.OfDateTime dt -> open(dt.date()) && open(dt.time()) ? null : dateTime(dt.date(), dt.time());
            case TimeStamp.OfTime t -> open(t.time()) ? null : "T" + time(t.time());
            case TimeStamp.OfSequenceNumber n -> "#" + n.sequenceNumber();
        };
    }

    private static boolean open(BACnetValue.Date d) {
        return d.year() < 0 && d.month() < 0 && d.day() < 0;
    }

    private static boolean open(BACnetValue.Time t) {
        return t.hour() < 0 && t.minute() < 0 && t.second() < 0;
    }

    private static String part(int v, int width) {
        if (v < 0) {
            return "*".repeat(width);
        }
        String digits = Integer.toString(v);
        return "0".repeat(Math.max(0, width - digits.length())) + digits;
    }
}
