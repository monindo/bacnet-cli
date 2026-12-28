package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlMap;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlValue;
import com.monindo.protocol.bacnet.cli.resolve.ScheduleText;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DateRange;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import com.monindo.protocol.bacnet.type.SpecialEventPeriod;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Reads and checks the {@code schedule} and {@code calendar} sections of an object, and makes the objects. */
final class ScheduleSpecReader {

    private ScheduleSpecReader() {
    }

    /** Whether the object is a Schedule or a Calendar. */
    static boolean isScheduleObject(ObjectType type) {
        return type.equals(ObjectType.SCHEDULE) || type.equals(ObjectType.CALENDAR);
    }

    /** The section of an object, or empty; a section that is not for this type is an error. */
    static Optional<ScheduleSpec> read(YamlMap m, ObjectIdentifier id) {
        for (ObjectType t : List.of(ObjectType.SCHEDULE, ObjectType.CALENDAR)) {
            if (m.has(t.name()) && !id.type().equals(t)) {
                throw m.error(id + ": '" + t.name() + "' does not apply to this object type");
            }
        }
        if (id.type().equals(ObjectType.CALENDAR)) {
            return Optional.of(m.map("calendar").map(ScheduleSpecReader::calendar)
                    .orElse(new ScheduleSpec.Calendar(List.of())));
        }
        if (!id.type().equals(ObjectType.SCHEDULE)) {
            return Optional.empty();
        }
        return Optional.of(schedule(m.map("schedule").orElseThrow(() -> m.error(id + ": a Schedule object needs "
                + "'schedule'"))));
    }

    private static ScheduleSpec calendar(YamlMap m) {
        List<CalendarEntry> dates = new ArrayList<>();
        for (YamlValue v : m.list("dates")) {
            if (v.isMap()) {
                YamlMap e = v.map();
                dates.add(ScheduleText.calendarEntry(e).orElseThrow(() -> e.error("dates: give date, from and to, or "
                        + "week-n-day")));
                e.noOtherKeys();
            } else {
                dates.add(new CalendarEntry.OfDate(ScheduleText.date(v)));
            }
        }
        m.noOtherKeys();
        return new ScheduleSpec.Calendar(dates);
    }

    private static ScheduleSpec schedule(YamlMap m) {
        List<ObjectIdentifier> targets = new ArrayList<>();
        for (YamlValue v : m.list("targets")) {
            ObjectIdentifier target = ServeConfigReader.identifier(m, "targets", v.text());
            if (typeOf(target).isEmpty()) {
                throw v.error("targets: " + target + " is not an output or a value");
            }
            if (targets.contains(target)) {
                throw v.error("targets: " + target + " is given twice");
            }
            targets.add(target);
        }
        if (targets.isEmpty() || targets.size() > Limits.SERVE_SCHEDULE_TARGETS) {
            throw m.error("schedule: give 'targets', 1 to " + Limits.SERVE_SCHEDULE_TARGETS + " outputs or values");
        }
        String own = typeOf(targets.get(0)).orElseThrow();
        for (ObjectIdentifier t : targets) {
            if (!typeOf(t).orElseThrow().equals(own)) {
                throw m.error("targets: give objects with the same kind of value");
            }
        }
        // The text of 'bacnet schedule show' says its value type: it must be the one of the targets.
        m.value("value-type").ifPresent(v -> {
            if (!Ascii.lower(v.text()).equals(own)) {
                throw v.error("value-type: the targets take " + own);
            }
        });
        BACnetValue byDefault = m.value("default").map(v -> ScheduleText.parse(v, v.text().strip(), own))
                .orElse(BACnetValue.Null.INSTANCE);
        ScheduleText.Parsed parts = ScheduleText.parts(m, own);
        Optional<DateRange> period = Optional.empty();
        if (m.has("from") || m.has("until")) {
            BACnetValue.Date open = new BACnetValue.Date(BACnetValue.Date.UNSPECIFIED, BACnetValue.Date.UNSPECIFIED,
                    BACnetValue.Date.UNSPECIFIED, BACnetValue.Date.UNSPECIFIED);
            period = Optional.of(new DateRange(m.value("from").map(ScheduleText::date).orElse(open),
                    m.value("until").map(ScheduleText::date).orElse(open)));
        }
        int priority = m.integer("priority", 1, 16).orElse(16);
        m.noOtherKeys();
        return new ScheduleSpec.Schedule(byDefault, parts.weekly(), parts.exceptions().orElse(List.of()), period,
                targets, priority);
    }

    /** The value type of an output or a value, in the words of {@link ScheduleText#TYPES}. */
    private static Optional<String> typeOf(ObjectIdentifier id) {
        ObjectType t = id.type();
        if (t.equals(ObjectType.ANALOG_OUTPUT) || t.equals(ObjectType.ANALOG_VALUE)) {
            return Optional.of("real");
        } else if (t.equals(ObjectType.BINARY_OUTPUT) || t.equals(ObjectType.BINARY_VALUE)) {
            return Optional.of("enumerated");
        } else if (t.equals(ObjectType.MULTI_STATE_OUTPUT) || t.equals(ObjectType.MULTI_STATE_VALUE)) {
            return Optional.of("unsigned");
        }
        return Optional.empty();
    }

    /** Checks that each target and each calendar is an object of the device, and that each value fits the targets. */
    static void check(Device d) {
        for (Point p : d.objects()) {
            if (!(p.schedule().orElse(null) instanceof ScheduleSpec.Schedule s)) {
                continue;
            }
            for (ObjectIdentifier id : s.targets()) {
                Point target = d.object(id).orElseThrow(() -> error(p, "targets: device " + d.instance() + " has no "
                        + id));
                if (target.source().isPresent()) {
                    throw error(p, "targets: " + id + " takes its value from a source");
                }
                values(s).filter(v -> !fits(target, v)).findFirst().ifPresent(v -> {
                    throw error(p, "the value " + ScheduleText.value(v) + " is not a value of " + id);
                });
            }
            for (SpecialEvent e : s.exceptions()) {
                if (e.period() instanceof SpecialEventPeriod.OfCalendarReference r && d.object(r.value()).isEmpty()) {
                    throw error(p, "exceptions: device " + d.instance() + " has no " + r.value());
                }
            }
        }
    }

    private static Stream<BACnetValue> values(ScheduleSpec.Schedule s) {
        return Stream.concat(Stream.of(s.byDefault()), Stream.concat(
                s.weekly().orElse(List.of()).stream().flatMap(d -> d.daySchedule().stream()),
                s.exceptions().stream().flatMap(e -> e.listOfTimeValues().stream())).map(v -> v.value()));
    }

    private static boolean fits(Point p, BACnetValue v) {
        return switch (v) {
            case BACnetValue.Real r -> Float.isFinite(r.value())
                    && (p.min().isEmpty() || r.value() >= p.min().get() && r.value() <= p.max().orElseThrow());
            case BACnetValue.Enumerated e -> e.value() <= 1;
            case BACnetValue.Unsigned u -> u.value() >= 1 && u.value() <= p.states().size();
            default -> true;
        };
    }

    private static CliException error(Point p, String message) {
        return new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + message);
    }

    /** Whether a schedule of the device writes this object: the object then needs a priority array. */
    static boolean isTarget(Device d, ObjectIdentifier id) {
        return d.objects().stream().anyMatch(p -> p.schedule().orElse(null) instanceof ScheduleSpec.Schedule s
                && s.targets().contains(id));
    }

    /** The builder of a Schedule or a Calendar. */
    static LocalObject.Builder builder(Point p) {
        int n = p.id().instance();
        LocalObject.Builder b = switch (p.schedule().orElseThrow()) {
            case ScheduleSpec.Calendar c -> LocalObject.calendar(n, p.name()).dateList(c.dates());
            case ScheduleSpec.Schedule s -> {
                LocalObject.Builder x = LocalObject.schedule(n, p.name()).scheduleDefault(s.byDefault())
                        .exceptionSchedule(s.exceptions()).priorityForWriting(Priority.of(s.priority()));
                s.weekly().ifPresent(x::weeklySchedule);
                s.period().ifPresent(x::effectivePeriod);
                s.targets().forEach(x::scheduleTarget);
                yield x;
            }
        };
        p.description().ifPresent(b::description);
        return b;
    }
}
