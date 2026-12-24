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
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.Address;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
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

/** {@code bacnet recipients}: who a Notification Class sends the alarms to. */
@Command(name = "recipients", description = "Show or change the Recipient_List of a Notification Class: the "
        + "destinations of the alarm and event notifications.")
public final class RecipientsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/recipients/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final Datatype<List<Destination>> LIST = Datatypes.listOf(Destination.TYPE);
    private static final PropertyReference PROPERTY = PropertyReference.of(PropertyIdentifier.RECIPIENT_LIST);
    private static final String RECIPIENT_HELP = "device:INSTANCE, or an IPv4 address with an optional port "
            + "(192.0.2.10 or 192.0.2.10:47808).";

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
        throw new CliException(ExitCode.USAGE, "bacnet recipients needs a command: show, add or remove");
    }

    /** {@code bacnet recipients show}. */
    @Command(name = "show", description = "Show the destinations of a Notification Class. It changes nothing.")
    public static final class Show extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "CLASS",
                description = "The instance of the Notification Class object.")
        private long instance;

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
            ObjectIdentifier nc = notificationClass(instance);
            List<Destination> list = LIST.decode(read(context, dev, nc));
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("notificationClass", instance);
                doc.put("recipients", list.stream().map(RecipientsCommand::json).toList());
                context.println(Json.write(doc, true));
                return ExitCode.SUCCESS.code();
            }
            Table table = new Table("RECIPIENT", "PROCESS", "CONFIRMED", "TRANSITIONS", "DAYS", "FROM", "TO", "NOTE");
            for (Destination d : list) {
                table.row(text(d.recipient()), d.processIdentifier(), d.issueConfirmedNotifications() ? "yes" : "no",
                        String.join(" ", transitions(d.transitions())), String.join(" ", days(d.validDays())),
                        time(d.fromTime()), time(d.toTime()), isBroadcast(d.recipient()) ? "broadcast" : "");
            }
            context.print(table.render());
            if (list.isEmpty()) {
                context.note("note: the list is empty: this class sends no notification");
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients add}. */
    @Command(name = "add", description = "Add a destination to a Notification Class, for every day and the whole "
            + "day. The command reads the list and writes it back with the new entry. Asks for confirmation; "
            + "--dry-run shows the write and sends nothing. The write goes to the audit trail.")
    public static final class Add extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "CLASS",
                description = "The instance of the Notification Class object.")
        private long instance;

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
            Recipient who = parse(recipient);
            if (isBroadcast(who)) {
                throw new CliException(ExitCode.USAGE, "RECIPIENT: a broadcast or multicast address would send "
                        + "every alarm to many hosts");
            }
            long process = processId(processId);
            EventTransitions wanted = transitionsOf(transitions);
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier nc = notificationClass(instance);
            BACnetValue before = read(context, dev, nc);
            List<Destination> list = new ArrayList<>(LIST.decode(before));
            Destination entry = new Destination(new DaysOfWeek(true, true, true, true, true, true, true),
                    new BACnetValue.Time(0, 0, 0, 0), new BACnetValue.Time(23, 59, 59, 99), who, process, confirmed,
                    wanted);
            if (list.contains(entry)) {
                context.note("note: the list has this destination already. Nothing was sent.");
                return ExitCode.SUCCESS.code();
            }
            list.removeIf(d -> d.recipient().equals(who) && d.processIdentifier() == process);
            list.add(entry);
            write(context, gate, format, dev, nc, before, LIST.encode(list));
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet recipients remove}. */
    @Command(name = "remove", description = "Remove the destinations of a recipient from a Notification Class. The "
            + "command reads the list and writes it back without them. Asks for confirmation; --dry-run shows the "
            + "write and sends nothing. The write goes to the audit trail.")
    public static final class Remove extends BaseCommand {

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "CLASS",
                description = "The instance of the Notification Class object.")
        private long instance;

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
            Recipient who = parse(recipient);
            long process = processId == null ? -1 : processId(processId);
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier nc = notificationClass(instance);
            BACnetValue before = read(context, dev, nc);
            List<Destination> list = new ArrayList<>(LIST.decode(before));
            if (!list.removeIf(d -> d.recipient().equals(who)
                    && (process < 0 || d.processIdentifier() == process))) {
                context.note("note: the list has no such destination. Nothing was sent.");
                return ExitCode.SUCCESS.code();
            }
            write(context, gate, format, dev, nc, before, LIST.encode(list));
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

    private static ObjectIdentifier notificationClass(long instance) {
        if (instance < 0 || instance > 4_194_302) {
            throw new CliException(ExitCode.USAGE, "CLASS: an instance, 0 to 4194302");
        }
        return new ObjectIdentifier(ObjectType.NOTIFICATION_CLASS, (int) instance);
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
    static Recipient parse(String text) {
        String s = Ascii.lower(text);
        String wrong = "RECIPIENT: give " + RECIPIENT_HELP;
        if (s.startsWith("device:")) {
            String n = s.substring("device:".length());
            if (!n.matches("[0-9]{1,7}") || Integer.parseInt(n) > 4_194_302) {
                throw new CliException(ExitCode.USAGE, wrong);
            }
            return new Recipient.OfDevice(new ObjectIdentifier(ObjectType.DEVICE, Integer.parseInt(n)));
        }
        int colon = s.indexOf(':');
        String host = colon < 0 ? s : s.substring(0, colon);
        String port = colon < 0 ? "47808" : s.substring(colon + 1);
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4 || !port.matches("[0-9]{1,5}") || Integer.parseInt(port) < 1
                || Integer.parseInt(port) > 65535) {
            throw new CliException(ExitCode.USAGE, wrong);
        }
        byte[] mac = new byte[6];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("[0-9]{1,3}") || Integer.parseInt(parts[i]) > 255) {
                throw new CliException(ExitCode.USAGE, wrong);
            }
            mac[i] = (byte) Integer.parseInt(parts[i]);
        }
        int p = Integer.parseInt(port);
        mac[4] = (byte) (p >> 8);
        mac[5] = (byte) p;
        return new Recipient.OfAddress(new Address(0, new BACnetValue.OctetString(mac)));
    }

    /** Whether a recipient is a broadcast or a multicast address. */
    static boolean isBroadcast(Recipient r) {
        if (!(r instanceof Recipient.OfAddress a)) {
            return false;
        }
        byte[] mac = a.value().macAddress().octets();
        if (mac.length == 0) {
            return true;
        }
        if (a.value().networkNumber() != 0 || mac.length != 6) {
            return false;
        }
        int first = mac[0] & 0xFF;
        boolean all = (mac[0] & mac[1] & mac[2] & mac[3] & 0xFF) == 0xFF;
        return all || (first >= 224 && first <= 239);
    }

    private static String text(Recipient r) {
        return switch (r) {
            case Recipient.OfDevice d -> "device:" + d.value().instance();
            case Recipient.OfAddress a -> address(a.value());
            case Recipient.Unknown u -> "unknown";
        };
    }

    private static String address(Address a) {
        byte[] mac = a.macAddress().octets();
        if (a.networkNumber() == 0 && mac.length == 6) {
            return (mac[0] & 0xFF) + "." + (mac[1] & 0xFF) + "." + (mac[2] & 0xFF) + "." + (mac[3] & 0xFF) + ":"
                    + (((mac[4] & 0xFF) << 8) | (mac[5] & 0xFF));
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : mac) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        return "net " + a.networkNumber() + " mac " + (mac.length == 0 ? "(broadcast)" : hex);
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
        String[] names = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            if (set[i]) {
                out.add(names[i]);
            }
        }
        return out;
    }

    private static String time(BACnetValue.Time t) {
        return Values.plain(t);
    }

    private static Map<String, Object> json(Destination d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recipient", text(d.recipient()));
        m.put("broadcast", isBroadcast(d.recipient()));
        m.put("processId", d.processIdentifier());
        m.put("confirmed", d.issueConfirmedNotifications());
        m.put("transitions", transitions(d.transitions()));
        m.put("days", days(d.validDays()));
        m.put("from", time(d.fromTime()));
        m.put("to", time(d.toTime()));
        return m;
    }
}
