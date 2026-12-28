package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlMap;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlValue;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
import com.monindo.protocol.bacnet.type.StatusFlags;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/** Reads and checks the event sections of an object: alarm, notify, watch, log, forward and alert. */
final class EventSpecReader {

    /** The section that each type of event object takes. */
    private static final Map<ObjectType, String> SECTIONS = Map.of(ObjectType.NOTIFICATION_CLASS, "notify",
            ObjectType.EVENT_ENROLLMENT, "watch", ObjectType.EVENT_LOG, "log", ObjectType.NOTIFICATION_FORWARDER,
            "forward", ObjectType.ALERT_ENROLLMENT, "alert");
    private static final List<String> TRANSITIONS = List.of("to-offnormal", "to-fault", "to-normal");
    private static final List<String> DAYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    private static final List<String> FLAGS = List.of("in-alarm", "fault", "overridden", "out-of-service");
    private static final Duration DAY = Duration.ofDays(1);

    private EventSpecReader() {
    }

    /** Whether a type exists for events only. */
    static boolean isEventObject(ObjectType type) {
        return SECTIONS.containsKey(type);
    }

    /** The event section of an object, or empty; a section that is not for this type is an error. */
    static Optional<EventSpec> read(YamlMap m, Shape shape, boolean output) {
        ObjectIdentifier id = shape.id();
        String own = SECTIONS.get(id.type());
        for (String s : List.of("notify", "watch", "forward", "alert")) {
            if (m.has(s) && !s.equals(own)) {
                throw m.error(id + ": '" + s + "' does not apply to this object type");
            }
        }
        boolean point = shape.analog() || shape.binary() || shape.multi();
        if (m.has("alarm") && !point) {
            throw m.error(id + ": 'alarm' is for an input, an output or a value");
        }
        if (point) {
            return m.map("alarm").map(a -> alarm(a, shape, output));
        }
        if (own == null) {
            return Optional.empty();
        }
        Optional<YamlMap> section = m.map(own);
        if (section.isEmpty() && (own.equals("watch") || own.equals("alert"))) {
            throw m.error(id + ": this object type needs '" + own + "'");
        }
        EventSpec spec = switch (own) {
            case "notify" -> section.map(EventSpecReader::notify).orElse(new EventSpec.NotificationClass(
                    List.of(127, 127, 127), EventTransitions.NONE, List.of()));
            case "watch" -> watch(section.orElseThrow());
            case "log" -> section.map(EventSpecReader::log).orElse(new EventSpec.EventLog(Limits.SERVE_LOG_BUFFER,
                    false, false));
            case "forward" -> section.map(EventSpecReader::forward).orElse(new EventSpec.Forwarder(List.of(),
                    OptionalLong.empty(), false));
            default -> new EventSpec.Alerts(notificationClass(section.orElseThrow()));
        };
        section.ifPresent(YamlMap::noOtherKeys);
        return Optional.of(spec);
    }

    private static int notificationClass(YamlMap m) {
        var n = m.integer("class", 0, 4_194_302);
        if (n.isEmpty()) {
            throw m.error("the key 'class' is missing: the instance of a Notification Class object of the device");
        }
        return n.getAsInt();
    }

    private static EventSpec.Reporting reporting(YamlMap m) {
        boolean event = m.value("type").map(v -> switch (v.text()) {
            case "alarm" -> false;
            case "event" -> true;
            default -> throw v.error("type: expected alarm or event");
        }).orElse(false);
        Duration delay = delay(m, "delay").orElse(Duration.ZERO);
        return new EventSpec.Reporting(notificationClass(m), event, transitions(m, "transitions", EventTransitions.ALL),
                delay, delay(m, "delay-normal"));
    }

    private static Optional<Duration> delay(YamlMap m, String key) {
        if (!m.has(key)) {
            return Optional.empty();
        }
        Duration d = m.value(key).filter(v -> v.text().strip().equals("0")).map(v -> Duration.ZERO)
                .orElseGet(() -> ServeConfigReader.duration(m, key, Duration.ZERO, Duration.ZERO, DAY));
        if (d.toMillis() % 1000 != 0) {
            throw m.error(key + ": whole seconds");
        }
        return Optional.of(d);
    }

    private static EventSpec alarm(YamlMap m, Shape shape, boolean output) {
        EventSpec.Reporting reporting = reporting(m);
        EventSpec.Rule rule;
        if (shape.analog()) {
            rule = limits(m, Optional.empty());
        } else if (output) {
            rule = new EventSpec.Feedback(object(m, "feedback").orElseThrow(() -> m.error("alarm: an output needs "
                    + "'feedback', the object that shows the state of the equipment")));
        } else {
            rule = new EventSpec.States(states(m, "states", shape), shape.multi() ? states(m, "fault-states", shape)
                    : List.of());
            EventSpec.States s = (EventSpec.States) rule;
            if (s.alarm().isEmpty() && s.fault().isEmpty() || shape.binary() && s.alarm().size() != 1) {
                throw m.error("alarm: give 'states'" + (shape.binary() ? ", one state: active or inactive"
                        : ", the states that are an alarm"));
            }
        }
        m.noOtherKeys();
        return new EventSpec.Alarm(reporting, rule);
    }

    private static List<BACnetValue> states(YamlMap m, String key, Shape shape) {
        List<BACnetValue> out = new ArrayList<>();
        for (YamlValue v : m.list(key)) {
            BACnetValue state = shape.value(v, v.text());
            if (!out.contains(state)) {
                out.add(state);
            }
        }
        return out;
    }

    private static EventSpec.Limits limits(YamlMap m, Optional<ObjectIdentifier> setpoint) {
        float min = setpoint.isPresent() ? 0 : -Float.MAX_VALUE;
        Optional<Float> high = m.value("high").map(v -> ServeConfigReader.real(v, "high", min, Float.MAX_VALUE));
        Optional<Float> low = m.value("low").map(v -> ServeConfigReader.real(v, "low", min, Float.MAX_VALUE));
        if (high.isEmpty() && low.isEmpty()) {
            throw m.error("give 'high', 'low' or both");
        }
        if (setpoint.isEmpty() && high.isPresent() && low.isPresent() && low.get() > high.get()) {
            throw m.error("'low' is above 'high'");
        }
        float deadband = m.value("deadband").map(v -> ServeConfigReader.real(v, "deadband", 0, Float.MAX_VALUE))
                .orElse(0f);
        return new EventSpec.Limits(high, low, deadband, setpoint);
    }

    private static Optional<ObjectIdentifier> object(YamlMap m, String key) {
        return m.value(key).map(v -> ServeConfigReader.identifier(m, key, v.text()));
    }

    /** An enrollment; its states are texts until {@link #check} knows the object that it watches. */
    private static EventSpec watch(YamlMap m) {
        ObjectIdentifier object = object(m, "object").orElseThrow(() -> m.error("watch: the key 'object' is missing"));
        EventSpec.Reporting reporting = reporting(m);
        List<EventSpec.Rule> rules = new ArrayList<>();
        if (m.has("high") || m.has("low")) {
            rules.add(limits(m, object(m, "setpoint")));
        }
        List<BACnetValue> states = new ArrayList<>();
        for (YamlValue v : m.list("states")) {
            states.add(BACnetValue.CharacterString.of(v.text()));
        }
        if (!states.isEmpty()) {
            rules.add(new EventSpec.States(states, List.of()));
        }
        object(m, "feedback").ifPresent(f -> rules.add(new EventSpec.Feedback(f)));
        m.value("change").ifPresent(v -> rules.add(new EventSpec.Change(ServeConfigReader.real(v, "change",
                Float.MIN_VALUE, Float.MAX_VALUE))));
        Set<String> flags = names(m, "flags", FLAGS);
        if (!flags.isEmpty()) {
            rules.add(new EventSpec.Flags(new StatusFlags(flags.contains("in-alarm"), flags.contains("fault"),
                    flags.contains("overridden"), flags.contains("out-of-service"))));
        }
        m.integer("records", 1, Limits.MAX_SERVE_LOG_BUFFER).ifPresent(n -> rules.add(new EventSpec.Records(n)));
        if (rules.size() != 1) {
            throw m.error("watch: give exactly one condition: high and low, states, feedback, change, flags or records");
        }
        return new EventSpec.Watch(object, reporting, rules.get(0));
    }

    private static EventSpec notify(YamlMap m) {
        List<Integer> priorities = new ArrayList<>();
        for (YamlValue v : m.list("priorities")) {
            priorities.add(ServeConfigReader.integer(v, "priorities", 0, 255));
        }
        if (priorities.isEmpty()) {
            priorities.addAll(List.of(127, 127, 127));
        }
        if (priorities.size() != 3) {
            throw m.error("notify.priorities: give three numbers, to offnormal, to fault and to normal: 0 is the "
                    + "highest priority, 255 the lowest");
        }
        return new EventSpec.NotificationClass(priorities, transitions(m, "ack-required", EventTransitions.NONE),
                recipients(m));
    }

    private static EventSpec log(YamlMap m) {
        int buffer = m.integer("buffer", com.monindo.protocol.bacnet.server.LocalObject.MIN_EVENT_LOG_BUFFER_SIZE,
                Limits.MAX_SERVE_LOG_BUFFER).orElse(Limits.SERVE_LOG_BUFFER);
        return new EventSpec.EventLog(buffer, m.bool("stop-when-full").orElse(false),
                m.bool("local-only").orElse(false));
    }

    private static EventSpec forward(YamlMap m) {
        return new EventSpec.Forwarder(recipients(m), m.value("process-id").map(v -> OptionalLong.of(process(v)))
                .orElse(OptionalLong.empty()), m.bool("local-only").orElse(false));
    }

    private static long process(YamlValue v) {
        String t = v.text().strip();
        if (t.matches("[0-9]{1,10}") && Long.parseLong(t) <= 0xFFFF_FFFFL) {
            return Long.parseLong(t);
        }
        throw v.error("process-id: expected an integer from 0 to 4294967295");
    }

    private static List<Destination> recipients(YamlMap m) {
        List<YamlValue> items = m.list("recipients");
        if (items.size() > Limits.MAX_ALLOW_WRITE) {
            throw m.error("recipients: at most " + Limits.MAX_ALLOW_WRITE);
        }
        List<Destination> out = new ArrayList<>();
        for (YamlValue v : items) {
            YamlMap r = v.map();
            YamlValue to = r.value("to").orElseThrow(() -> r.error("recipients: the key 'to' is missing"));
            Recipient who = Recipients.parse(to.text()).orElseThrow(() -> to.error("to: give " + Recipients.FORMS));
            if (Recipients.isBroadcast(who)) {
                throw to.error("to: a broadcast or multicast address would send every alarm to many hosts");
            }
            Set<String> days = names(r, "days", DAYS);
            BACnetValue.Time from = clock(r, "from", new BACnetValue.Time(0, 0, 0, 0));
            BACnetValue.Time until = clock(r, "until", new BACnetValue.Time(23, 59, 59, 99));
            if (from.hour() * 60 + from.minute() > until.hour() * 60 + until.minute()) {
                throw r.error("'until' is before 'from': for a window over midnight, give two recipients");
            }
            out.add(new Destination(new DaysOfWeek(on(days, 0), on(days, 1), on(days, 2), on(days, 3), on(days, 4),
                    on(days, 5), on(days, 6)), from, until, who, r.value("process-id").map(EventSpecReader::process)
                    .orElse(0L), r.bool("confirmed").orElse(false), transitions(r, "transitions",
                    EventTransitions.ALL)));
            r.noOtherKeys();
        }
        return out;
    }

    private static boolean on(Set<String> days, int day) {
        return days.isEmpty() || days.contains(DAYS.get(day));
    }

    private static BACnetValue.Time clock(YamlMap m, String key, BACnetValue.Time byDefault) {
        return m.value(key).map(v -> {
            String t = v.text().strip();
            if (!t.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
                throw v.error(key + ": expected a time in quotes, such as \"08:00\"");
            }
            return new BACnetValue.Time(Integer.parseInt(t.substring(0, 2)), Integer.parseInt(t.substring(3)), 0, 0);
        }).orElse(byDefault);
    }

    private static EventTransitions transitions(YamlMap m, String key, EventTransitions byDefault) {
        if (!m.has(key)) {
            return byDefault;
        }
        Set<String> set = names(m, key, TRANSITIONS);
        return new EventTransitions(set.contains("to-offnormal"), set.contains("to-fault"), set.contains("to-normal"));
    }

    private static Set<String> names(YamlMap m, String key, List<String> allowed) {
        Set<String> out = new LinkedHashSet<>();
        for (YamlValue v : m.list(key)) {
            if (!allowed.contains(v.text())) {
                throw v.error(key + ": expected " + String.join(", ", allowed));
            }
            out.add(v.text());
        }
        return out;
    }

    // ---- the references between the objects of a device ----------------------------------------------------------

    /** Checks that each class, watched object, set point and feedback exists in the device and has the right type. */
    static void check(Device d) {
        for (Point p : d.objects()) {
            switch (p.event().orElse(null)) {
                case null -> { }
                case EventSpec.Alarm a -> {
                    hasClass(d, p, a.reporting().notificationClass());
                    if (a.rule() instanceof EventSpec.Feedback f) {
                        Point shown = feedback(d, p, p, f);
                        if (shown.source().filter(s -> !(s instanceof ServeConfig.Static)).isEmpty()) {
                            throw error(p, "alarm.feedback: " + f.object() + " needs a source that changes");
                        }
                    }
                }
                case EventSpec.Watch w -> {
                    hasClass(d, p, w.reporting().notificationClass());
                    watched(d, p, w);
                }
                case EventSpec.Alerts a -> hasClass(d, p, a.notificationClass());
                case EventSpec.Forwarder f -> {
                    ObjectIdentifier own = new ObjectIdentifier(ObjectType.DEVICE, d.instance());
                    if (f.recipients().stream().anyMatch(r -> r.recipient().equals(new Recipient.OfDevice(own)))) {
                        throw error(p, "forward.recipients: a forwarder cannot send to its own device");
                    }
                }
                default -> { }
            }
        }
    }

    private static CliException error(Point p, String message) {
        return new CliException(ExitCode.USAGE, p.where() + ": " + p.id() + ": " + message);
    }

    private static void hasClass(Device d, Point p, int instance) {
        if (d.object(new ObjectIdentifier(ObjectType.NOTIFICATION_CLASS, instance)).isEmpty()) {
            throw error(p, "class: device " + d.instance() + " has no notification-class," + instance);
        }
    }

    private static Point feedback(Device d, Point p, Point command, EventSpec.Feedback f) {
        Optional<Point> shown = d.object(f.object()).filter(x -> !x.id().equals(command.id())
                && (command.binary() && x.binary() || command.multiState() && x.multiState()
                && x.states().size() <= command.states().size()));
        return shown.orElseThrow(() -> error(p, "feedback: " + f.object() + " is not an object of device "
                + d.instance() + " with the same kind of value as " + command.id()));
    }

    private static void watched(Device d, Point p, EventSpec.Watch w) {
        Optional<Point> found = d.object(w.object());
        boolean fits = found.isPresent() && switch (w.rule()) {
            case EventSpec.Limits l -> found.get().analog() && l.setpoint().map(s -> d.object(s)
                    .filter(Point::analog).isPresent()).orElse(true);
            case EventSpec.States s -> found.get().binary() || found.get().multiState();
            case EventSpec.Feedback f -> found.get().binary() || found.get().multiState();
            case EventSpec.Change c -> found.get().analog();
            case EventSpec.Flags f -> found.get().hasValue();
            case EventSpec.Records r -> found.get().trendLog() || found.get().id().type().equals(ObjectType.EVENT_LOG);
        };
        if (!fits) {
            throw error(p, "watch: " + w.object() + ", or the object that the condition names, is not an object of "
                    + "device " + d.instance() + " that this condition can watch");
        }
        if (w.rule() instanceof EventSpec.Feedback f) {
            feedback(d, p, found.get(), f);
        }
        if (w.rule() instanceof EventSpec.States s) {
            states(p, found.get(), s);
        }
    }

    /**
     * The states of an enrollment as values of the object that it watches.
     *
     * @throws CliException with {@link ExitCode#USAGE} for a text that is not a state of the object
     */
    static List<BACnetValue> states(Point p, Point watched, EventSpec.States s) {
        List<BACnetValue> out = new ArrayList<>();
        for (BACnetValue v : s.alarm()) {
            String text = ((BACnetValue.CharacterString) v).text();
            out.add(PointValues.of(Shape.of(watched), text).orElseThrow(() -> error(p, "watch.states: '"
                    + com.monindo.protocol.bacnet.cli.output.Text.escape(text) + "' is not a state of "
                    + watched.id())));
        }
        return out;
    }
}
