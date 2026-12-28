package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.EventNotificationSubscription;
import com.monindo.protocol.bacnet.type.Recipient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet recipients}: who a Notification Class or a Notification Forwarder sends the alarms to. */
@Command(name = "recipients", description = "Show or change who receives the alarm and event "
        + "notifications: the destinations of a Notification Class or of a Notification Forwarder, and the timed "
        + "subscriptions of a forwarder.")
public final class RecipientsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/recipients/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final Datatype<List<Destination>> LIST = Datatypes.listOf(Destination.TYPE);
    private static final PropertyReference PROPERTY = PropertyReference.of(PropertyIdentifier.RECIPIENT_LIST);
    private static final PropertyReference SUBSCRIBED = PropertyReference.of(PropertyIdentifier.SUBSCRIBED_RECIPIENTS);
    private static final Datatype<List<EventNotificationSubscription>> SUBSCRIPTIONS =
            Datatypes.listOf(EventNotificationSubscription.TYPE);
    private static final String RECIPIENT_HELP = Recipients.FORMS + ".";
    private static final String OBJECT_HELP = "The Notification Class: its instance (10) or nc:10; or a Notification "
            + "Forwarder: nf:1.";
    private static final String FORWARDER_HELP = "The Notification Forwarder: nf:1.";
    private static final List<String> DAYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public RecipientsCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return List.of();
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() {
        throw new CliException(ExitCode.USAGE, "bacnet recipients needs a command: show, add, remove, "
                + "subscribe or unsubscribe");
    }

    /** {@code bacnet recipients show}. */
    @Command(name = "show", description = "Show the destinations of a Notification Class or of a Notification "
            + "Forwarder, and the subscriptions of the forwarder. It changes nothing.")
    public static final class Show extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "OBJECT",
                description = OBJECT_HELP)
        private String list;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Show(Context context) {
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
            OutputFormat format = context.format("recipients show", OUTPUTS);
            DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
            ObjectIdentifier nc = holder(list);
            List<Destination> entries = LIST.decode(read(context, dev, nc));
            List<EventNotificationSubscription> subscribed = nc.type().equals(ObjectType.NOTIFICATION_FORWARDER)
                    ? subscriptions(context, dev, nc) : List.of();
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("object", Values.object(nc));
                doc.put("notificationClass", nc.type().equals(ObjectType.NOTIFICATION_CLASS) ? nc.instance() : null);
                doc.put("recipients", entries.stream().map(RecipientsCommand::json).toList());
                if (nc.type().equals(ObjectType.NOTIFICATION_FORWARDER)) {
                    doc.put("subscriptions", subscribed.stream().map(RecipientsCommand::json).toList());
                }
                context.println(Json.write(doc, true));
                return ExitCode.SUCCESS.code();
            }
            Table table = new Table("RECIPIENT", "PROCESS", "CONFIRMED", "TRANSITIONS", "DAYS", "FROM", "TO", "NOTE");
            for (Destination d : entries) {
                table.row(Recipients.text(d.recipient()), d.processIdentifier(), d.issueConfirmedNotifications() ? "yes" : "no",
                        String.join(" ", transitions(d.transitions())), String.join(" ", days(d.validDays())),
                        time(d.fromTime()), time(d.toTime()), Recipients.isBroadcast(d.recipient()) ? "broadcast" : "");
            }
            context.print(table.render());
            if (!subscribed.isEmpty()) {
                Table timed = new Table("SUBSCRIBED RECIPIENT", "PROCESS", "CONFIRMED", "MINUTES LEFT", "NOTE");
                for (EventNotificationSubscription d : subscribed) {
                    timed.row(Recipients.text(d.recipient()), d.processIdentifier(),
                            d.issueConfirmedNotifications() ? "yes" : "no", d.timeRemaining(),
                            Recipients.isBroadcast(d.recipient()) ? "broadcast" : "");
                }
                context.print(timed.render());
            }
            if (entries.isEmpty() && subscribed.isEmpty()) {
                context.note("note: the list is empty: " + Values.object(nc) + " sends no notification");
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients add}. */
    @Command(name = "add", description = "Add a destination to a Notification Class or to a Notification "
            + "Forwarder. The command reads the list and writes it back with the new entry. Asks for confirmation; "
            + "--dry-run shows the write and sends nothing. The write goes to the audit trail.")
    public static final class Add extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "OBJECT",
                description = OBJECT_HELP)
        private String list;

        @Parameters(index = "2", paramLabel = "RECIPIENT", description = RECIPIENT_HELP)
        private String recipient;

        @Option(names = "--process-id", paramLabel = "N",
                description = "The process identifier that the notifications carry, 0 to 4294967295. Default: 0.")
        private Long processId;

        @Option(names = "--confirmed",
                description = "Ask for confirmed notifications. Default: unconfirmed.")
        private boolean confirmed;

        @Option(names = "--transitions", paramLabel = "LIST", split = ",",
                description = "Comma-separated: to-offnormal, to-fault, to-normal. Default: all three.")
        private List<String> transitions;

        @Option(names = "--days", paramLabel = "LIST", split = ",",
                description = "Comma-separated: mon, tue, wed, thu, fri, sat, sun. Default: every day.")
        private List<String> days;

        @Option(names = "--from", paramLabel = "HH:MM",
                description = "The start of the time window, in the local time of the device. Default: 00:00.")
        private String from;

        @Option(names = "--to", paramLabel = "HH:MM",
                description = "The end of the time window, not before --from. Default: the end of the day.")
        private String to;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Add(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "recipients add");
            gate.checkAllowed();
            OutputFormat format = context.format("recipients add", OUTPUTS);
            Recipient who = recipient(recipient);
            if (Recipients.isBroadcast(who)) {
                throw new CliException(ExitCode.USAGE, "RECIPIENT: a broadcast or multicast address would send "
                        + "every alarm to many hosts");
            }
            long process = processId(processId);
            EventTransitions wanted = transitionsOf(transitions);
            DaysOfWeek valid = daysOf(days);
            BACnetValue.Time start = from == null ? new BACnetValue.Time(0, 0, 0, 0) : clock(from, "--from");
            BACnetValue.Time end = to == null ? new BACnetValue.Time(23, 59, 59, 99) : clock(to, "--to");
            if (start.hour() * 60 + start.minute() > end.hour() * 60 + end.minute()) {
                throw new CliException(ExitCode.USAGE, "--to is before --from: for a window over midnight, add two "
                        + "destinations with different process identifiers");
            }
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier nc = holder(list);
            BACnetValue before = read(context, dev, nc);
            List<Destination> entries = new ArrayList<>(LIST.decode(before));
            Destination entry = new Destination(valid, start, end, who, process, confirmed, wanted);
            if (entries.contains(entry)) {
                context.note("note: the list has this destination already. Nothing was sent.");
                return ExitCode.SUCCESS.code();
            }
            entries.removeIf(d -> d.recipient().equals(who) && d.processIdentifier() == process);
            entries.add(entry);
            write(context, gate, format, dev, nc, before, LIST.encode(entries));
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients remove}. */
    @Command(name = "remove", description = "Remove the destinations of a recipient from a Notification Class or "
            + "from a Notification Forwarder. The command reads the list and writes it back without them. Asks for confirmation; --dry-run shows the "
            + "write and sends nothing. The write goes to the audit trail.")
    public static final class Remove extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "OBJECT",
                description = OBJECT_HELP)
        private String list;

        @Parameters(index = "2", paramLabel = "RECIPIENT", description = RECIPIENT_HELP)
        private String recipient;

        @Option(names = "--process-id", paramLabel = "N",
                description = "Remove only the entry with this process identifier. Default: every entry of the "
                        + "recipient.")
        private Long processId;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Remove(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "recipients remove");
            gate.checkAllowed();
            OutputFormat format = context.format("recipients remove", OUTPUTS);
            Recipient who = recipient(recipient);
            long process = processId == null ? -1 : processId(processId);
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier nc = holder(list);
            BACnetValue before = read(context, dev, nc);
            List<Destination> entries = new ArrayList<>(LIST.decode(before));
            if (!entries.removeIf(d -> d.recipient().equals(who)
                    && (process < 0 || d.processIdentifier() == process))) {
                context.note("note: the list has no such destination. Nothing was sent.");
                return ExitCode.SUCCESS.code();
            }
            write(context, gate, format, dev, nc, before, LIST.encode(entries));
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients subscribe}. */
    @Command(name = "subscribe", description = "Subscribe a recipient to a Notification Forwarder for a time. The "
            + "forwarder removes it when the time ends; send the command again before that to continue. Sends "
            + "AddListElement. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to "
            + "the audit trail.")
    public static final class Subscribe extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "FORWARDER", description = FORWARDER_HELP)
        private String list;

        @Parameters(index = "2", paramLabel = "RECIPIENT", description = RECIPIENT_HELP)
        private String recipient;

        @Option(names = "--for", paramLabel = "DURATION", converter = DurationConverter.class,
                description = "How long, 1m to 7d, in whole minutes. Default: 1h.")
        private Duration time;

        @Option(names = "--process-id", paramLabel = "N",
                description = "The process identifier that the notifications carry, 0 to 4294967295. Default: 0.")
        private Long processId;

        @Option(names = "--confirmed",
                description = "Ask for confirmed notifications. Default: unconfirmed.")
        private boolean confirmed;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Subscribe(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "recipients subscribe");
            gate.checkAllowed();
            OutputFormat format = context.format("recipients subscribe", OUTPUTS);
            ObjectIdentifier nf = forwarder(list);
            Recipient who = recipient(recipient);
            if (Recipients.isBroadcast(who)) {
                throw new CliException(ExitCode.USAGE, "RECIPIENT: a broadcast or multicast address would send "
                        + "every alarm to many hosts");
            }
            Duration length = time == null ? Duration.ofHours(1) : time;
            if (length.compareTo(Duration.ofMinutes(1)) < 0 || length.compareTo(Duration.ofDays(7)) > 0
                    || length.toMillis() % 60_000 != 0) {
                throw new CliException(ExitCode.USAGE, "--for: must be 1m to 7d, in whole minutes");
            }
            EventNotificationSubscription entry = new EventNotificationSubscription(who, processId(processId),
                    confirmed, length.toMinutes());
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            change(context, gate, format, dev, nf, List.of(entry), false, "subscribe " + Recipients.text(who)
                    + ", process " + entry.processIdentifier() + ", to " + Values.object(nf) + " for "
                    + entry.timeRemaining() + " minutes");
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients unsubscribe}. */
    @Command(name = "unsubscribe", description = "Remove the subscriptions of a recipient from a Notification Forwarder. "
            + "Sends RemoveListElement. Asks for confirmation; --dry-run shows the request and sends nothing. The "
            + "request goes to the audit trail.")
    public static final class Unsubscribe extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "FORWARDER", description = FORWARDER_HELP)
        private String list;

        @Parameters(index = "2", paramLabel = "RECIPIENT", description = RECIPIENT_HELP)
        private String recipient;

        @Option(names = "--process-id", paramLabel = "N",
                description = "Remove only the subscription with this process identifier. Default: every one of the "
                        + "recipient.")
        private Long processId;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Unsubscribe(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "recipients unsubscribe");
            gate.checkAllowed();
            OutputFormat format = context.format("recipients unsubscribe", OUTPUTS);
            ObjectIdentifier nf = forwarder(list);
            Recipient who = recipient(recipient);
            long process = processId == null ? -1 : processId(processId);
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            List<EventNotificationSubscription> gone = subscriptions(context, dev, nf).stream()
                    .filter(s -> s.recipient().equals(who) && (process < 0 || s.processIdentifier() == process))
                    .toList();
            if (gone.isEmpty()) {
                context.note("note: the forwarder has no such subscription. Nothing was sent.");
                return ExitCode.SUCCESS.code();
            }
            change(context, gate, format, dev, nf, gone, true, "unsubscribe " + Recipients.text(who) + " from "
                    + Values.object(nf));
            return ExitCode.SUCCESS.code();
        }
    }

    private static BACnetValue read(Context context, DeviceIdentifier dev, ObjectIdentifier nc)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        return session.await(session.client().readProperty(dev, nc, PROPERTY));
    }

    private static void write(Context context, SafetyGate gate, OutputFormat format, DeviceIdentifier dev,
            ObjectIdentifier nc, BACnetValue before, BACnetValue after)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        Change change = new Change(dev, Changes.address(context, dev), nc, PROPERTY, Optional.empty(),
                Optional.of(before), after);
        SafetyGate.Result result = gate.apply(List.of(change), c -> {
            context.trace("WriteProperty " + SafetyGate.describe(c));
            session.await(session.client().writeProperty(dev, nc, PROPERTY, after));
        });
        Changes.write(context, format, SCHEMA, List.of(change), result);
    }

    /** The object that holds the list: a Notification Class, by its instance too, or a Notification Forwarder. */
    private static ObjectIdentifier holder(String text) {
        if (text.matches("[0-9]{1,7}") && Integer.parseInt(text) <= 4_194_302) {
            return new ObjectIdentifier(ObjectType.NOTIFICATION_CLASS, Integer.parseInt(text));
        }
        if (ObjectNames.parse(text) instanceof ObjectNames.ObjectRef.Id id && id.id().instance() <= 4_194_302
                && (id.id().type().equals(ObjectType.NOTIFICATION_CLASS)
                || id.id().type().equals(ObjectType.NOTIFICATION_FORWARDER))) {
            return id.id();
        }
        throw new CliException(ExitCode.USAGE, "OBJECT: give the instance of a Notification Class, 0 to 4194302, nc:10 "
                + "or nf:1");
    }

    private static ObjectIdentifier forwarder(String text) {
        ObjectIdentifier id = holder(text);
        if (!id.type().equals(ObjectType.NOTIFICATION_FORWARDER)) {
            throw new CliException(ExitCode.USAGE, "FORWARDER: only a Notification Forwarder takes subscriptions, such as "
                    + "nf:1; for a Notification Class, use recipients add");
        }
        return id;
    }

    private static List<EventNotificationSubscription> subscriptions(Context context, DeviceIdentifier dev,
            ObjectIdentifier nf) throws BACnetException, InterruptedException {
        Session session = context.session();
        return SUBSCRIPTIONS.decode(session.await(session.client().readProperty(dev, nf, SUBSCRIBED)));
    }

    /** Sends a change of Subscribed_Recipients with AddListElement or RemoveListElement, after the safety rules. */
    private static void change(Context context, SafetyGate gate, OutputFormat format, DeviceIdentifier dev,
            ObjectIdentifier nf, List<EventNotificationSubscription> elements, boolean removal, String summary)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("property", SUBSCRIBED.property().name());
        fields.put("elements", elements.stream().map(RecipientsCommand::json).toList());
        List<Action> plan = List.of(new Action(dev, Changes.address(context, dev),
                removal ? "remove-list-element" : "add-list-element", Optional.of(nf), fields, summary));
        SafetyGate.Result result = gate.apply(plan, a -> {
            context.trace(SafetyGate.describe(a));
            BACnetValue list = SUBSCRIPTIONS.encode(elements);
            session.await(removal ? session.client().removeListElement(dev, nf, SUBSCRIBED, list)
                    : session.client().addListElement(dev, nf, SUBSCRIBED, list));
        });
        Changes.writeActions(context, format, SCHEMA, plan, result, Map.of());
    }

    private static DaysOfWeek daysOf(List<String> names) {
        if (names == null) {
            return new DaysOfWeek(true, true, true, true, true, true, true);
        }
        Set<String> set = new LinkedHashSet<>();
        for (String n : names) {
            String name = Ascii.lower(n.trim());
            if (!DAYS.contains(name)) {
                throw new CliException(ExitCode.USAGE, "--days: give " + String.join(", ", DAYS));
            }
            set.add(name);
        }
        return new DaysOfWeek(set.contains("mon"), set.contains("tue"), set.contains("wed"), set.contains("thu"),
                set.contains("fri"), set.contains("sat"), set.contains("sun"));
    }

    private static BACnetValue.Time clock(String text, String option) {
        if (!text.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
            throw new CliException(ExitCode.USAGE, option + ": expected a time such as 08:00");
        }
        return new BACnetValue.Time(Integer.parseInt(text.substring(0, 2)), Integer.parseInt(text.substring(3)), 0, 0);
    }

    private static long processId(Long value) {
        long p = value == null ? 0 : value;
        if (p < 0 || p > 0xFFFF_FFFFL) {
            throw new CliException(ExitCode.USAGE, "--process-id: must be 0 to 4294967295");
        }
        return p;
    }

    private static EventTransitions transitionsOf(List<String> names) {
        if (names == null) {
            return new EventTransitions(true, true, true);
        }
        Set<String> set = new LinkedHashSet<>();
        for (String n : names) {
            String name = Ascii.lower(n.trim());
            if (!Events.TRANSITIONS.contains(name)) {
                throw new CliException(ExitCode.USAGE, "--transitions: give to-offnormal, to-fault, to-normal");
            }
            set.add(name);
        }
        return new EventTransitions(set.contains("to-offnormal"), set.contains("to-fault"),
                set.contains("to-normal"));
    }

    /** A recipient from the command line; no name is looked up. */
    private static Recipient recipient(String text) {
        return Recipients.parse(text).orElseThrow(() -> new CliException(ExitCode.USAGE, "RECIPIENT: give "
                + Recipients.FORMS));
    }

    private static List<String> transitions(EventTransitions t) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            if (Events.acknowledged(t, i)) {
                out.add(Events.TRANSITIONS.get(i));
            }
        }
        return out;
    }

    private static List<String> days(DaysOfWeek d) {
        boolean[] set = {d.monday(), d.tuesday(), d.wednesday(), d.thursday(), d.friday(), d.saturday(), d.sunday()};
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            if (set[i]) {
                out.add(DAYS.get(i));
            }
        }
        return out;
    }

    private static String time(BACnetValue.Time t) {
        return Values.plain(t);
    }

    private static Map<String, Object> json(Destination d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recipient", Recipients.text(d.recipient()));
        m.put("broadcast", Recipients.isBroadcast(d.recipient()));
        m.put("processId", d.processIdentifier());
        m.put("confirmed", d.issueConfirmedNotifications());
        m.put("transitions", transitions(d.transitions()));
        m.put("days", days(d.validDays()));
        m.put("from", time(d.fromTime()));
        m.put("to", time(d.toTime()));
        return m;
    }

    private static Map<String, Object> json(EventNotificationSubscription s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recipient", Recipients.text(s.recipient()));
        m.put("broadcast", Recipients.isBroadcast(s.recipient()));
        m.put("processId", s.processIdentifier());
        m.put("confirmed", s.issueConfirmedNotifications());
        m.put("minutesRemaining", s.timeRemaining());
        return m;
    }
}
