package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet bbmd}: the group of the BBMD commands. */
@Command(name = "bbmd", description = "Read or change the tables of a BBMD, or run a BBMD for a test "
        + "network.")
public final class BbmdCommand extends BaseCommand {

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public BbmdCommand(Context context) {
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
        throw new CliException(ExitCode.USAGE, "bacnet bbmd needs a command: show, add, remove, set, unregister or run");
    }

    /** {@code bacnet bbmd show}: the broadcast distribution table and the foreign device table of a BBMD. */
    @Command(name = "show", description = "Read the broadcast distribution table (BDT) and the foreign device table "
            + "(FDT) of a BBMD. A BBMD that does not answer one of them gives an error line for that table.")
    public static final class Show extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/bbmd-show/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "ADDRESS[:PORT]",
                description = "The IPv4 address of the BBMD, and its UDP port when it is not 47808.")
        private String address;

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
        public Integer call() throws InterruptedException {
            OutputFormat format = context.format("bbmd show", OUTPUTS);
            InetSocketAddress bbmd = Addresses.socket(address, 47_808, "ADDRESS");
            Session session = context.session();
            List<BroadcastDistributionEntry> bdt = null;
            List<ForeignDeviceEntry> fdt = null;
            String bdtError = null;
            String fdtError = null;
            try {
                bdt = session.await(session.client().readBroadcastDistributionTable(bbmd));
            } catch (BACnetException e) {
                bdtError = Failure.text(e);
            }
            try {
                fdt = session.await(session.client().readForeignDeviceTable(bbmd));
            } catch (BACnetException e) {
                fdtError = Failure.text(e);
            }
            if (bdtError != null && fdtError != null) {
                throw new CliException(ExitCode.NO_ANSWER, "the BBMD " + address + " gave no table: BDT: " + bdtError
                        + "; FDT: " + fdtError);
            }
            int code = bdtError != null || fdtError != null ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("bbmd", bbmd.getAddress().getHostAddress() + ":" + bbmd.getPort());
                List<Object> b = new ArrayList<>();
                if (bdt != null) {
                    for (BroadcastDistributionEntry e : bdt) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("address", e.address().getAddress().getHostAddress() + ":" + e.address().getPort());
                        m.put("mask", e.mask().getHostAddress());
                        b.add(m);
                    }
                }
                List<Object> f = new ArrayList<>();
                if (fdt != null) {
                    for (ForeignDeviceEntry e : fdt) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("address", e.address().getAddress().getHostAddress() + ":" + e.address().getPort());
                        m.put("ttl", e.timeToLive().toSeconds());
                        m.put("remaining", e.remaining().toSeconds());
                        f.add(m);
                    }
                }
                doc.put("bdt", bdt == null ? null : b);
                doc.put("bdtError", bdtError);
                doc.put("fdt", fdt == null ? null : f);
                doc.put("fdtError", fdtError);
                context.println(Json.write(doc, true));
                return code;
            }
            context.println("broadcast distribution table" + (bdtError != null ? ": " + bdtError : ""));
            if (bdt != null) {
                Table t = new Table("ADDRESS", "MASK");
                bdt.forEach(e -> t.row(e.address().getAddress().getHostAddress() + ":" + e.address().getPort(),
                        e.mask().getHostAddress()));
                context.print(t.render());
            }
            context.println("foreign device table" + (fdtError != null ? ": " + fdtError : ""));
            if (fdt != null) {
                Table t = new Table("ADDRESS", "TTL", "REMAINING");
                fdt.forEach(e -> t.row(e.address().getAddress().getHostAddress() + ":" + e.address().getPort(),
                        e.timeToLive().toSeconds() + "s", e.remaining().toSeconds() + "s"));
                context.print(t.render());
            }
            return code;
        }
    }

    /** What the commands that write the broadcast distribution table share. */
    private abstract static class TableChange extends BaseCommand {
        /** The most entries of a table. */
        static final int MAX_ENTRIES = 128;
        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "ADDRESS[:PORT]",
                description = "The IPv4 address of the BBMD, and its UDP port when it is not 47808.")
        private String address;

        @Parameters(index = "1..*", arity = "1..*", paramLabel = "PEER[:PORT][/MASK]",
                description = "The entries: the IPv4 address of each BBMD, its UDP port when it is not 47808, and its "
                        + "broadcast distribution mask, 255.255.255.255 by default.")
        private List<String> peers = new ArrayList<>();

        TableChange(Context context) {
            super(context);
        }

        @Override
        public List<OutputFormat> outputs() {
            return OUTPUTS;
        }

        /** The table to write. */
        abstract List<BroadcastDistributionEntry> next(List<BroadcastDistributionEntry> now,
                List<BroadcastDistributionEntry> given);

        int change(String name) throws BACnetException, InterruptedException {
            SafetyGate gate = new SafetyGate(context, "bbmd " + name);
            gate.checkAllowed();
            OutputFormat format = context.format("bbmd " + name, OUTPUTS);
            InetSocketAddress bbmd = Addresses.socket(address, 47_808, "ADDRESS");
            List<BroadcastDistributionEntry> given = new ArrayList<>();
            for (String p : peers) {
                BroadcastDistributionEntry e = Run.peer(p, "PEER");
                if (given.stream().anyMatch(g -> g.address().equals(e.address()))) {
                    throw new CliException(ExitCode.USAGE, "PEER: " + text(e) + " is given twice");
                }
                given.add(e);
            }
            Session session = context.session();
            List<BroadcastDistributionEntry> before = session.await(session.client()
                    .readBroadcastDistributionTable(bbmd));
            List<BroadcastDistributionEntry> after = next(before, given);
            if (after.size() > MAX_ENTRIES) {
                throw new CliException(ExitCode.USAGE, "the table would have " + after.size() + " entries, more than "
                        + MAX_ENTRIES);
            }
            List<String> was = before.stream().map(BbmdCommand::text).toList();
            List<String> will = after.stream().map(BbmdCommand::text).toList();
            if (after.stream().noneMatch(e -> e.address().equals(bbmd)) && !after.isEmpty()) {
                context.note("warning: the new table does not hold the BBMD itself, " + socket(bbmd) + ": a BBMD needs "
                        + "its own entry to forward broadcasts");
            }
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("before", was);
            fields.put("after", will);
            Announcement a = new Announcement(socket(bbmd), Optional.of(BACnetAddress.ip(bbmd)),
                    "write-broadcast-distribution-table", fields, "write the broadcast distribution table of the BBMD "
                    + socket(bbmd) + ", from " + (was.isEmpty() ? "no entry" : String.join(", ", was)) + " to "
                    + (will.isEmpty() ? "no entry" : String.join(", ", will)));
            SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(session.client()
                    .writeBroadcastDistributionTable(bbmd, after)));
            Changes.writeActions(context, format, schema(), List.of(a), result, Map.of());
            return ExitCode.SUCCESS.code();
        }
    }

    private static String socket(InetSocketAddress a) {
        return a.getAddress().getHostAddress() + ":" + a.getPort();
    }

    private static String text(BroadcastDistributionEntry e) {
        return socket(e.address()) + "/" + e.mask().getHostAddress();
    }

    /** {@code bacnet bbmd add}. */
    @Command(name = "add", description = "Add BBMDs to the broadcast distribution table of a BBMD. "
            + "The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks "
            + "for confirmation; --dry-run shows both tables. The request goes to the audit trail.")
    public static final class Add extends TableChange {
        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/bbmd-add/1";

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Add(Context context) {
            super(context);
        }

        @Override
        public String schema() {
            return SCHEMA;
        }

        @Override
        List<BroadcastDistributionEntry> next(List<BroadcastDistributionEntry> now,
                List<BroadcastDistributionEntry> given) {
            List<BroadcastDistributionEntry> table = new ArrayList<>(now);
            for (BroadcastDistributionEntry e : given) {
                if (now.stream().anyMatch(n -> n.address().equals(e.address()))) {
                    throw new CliException(ExitCode.USAGE, "the table has " + socket(e.address()) + " already");
                }
                table.add(e);
            }
            return table;
        }

        @Override
        public Integer call() throws BACnetException, InterruptedException {
            return change("add");
        }
    }

    /** {@code bacnet bbmd remove}. */
    @Command(name = "remove", description = "Remove BBMDs from the broadcast distribution table of a BBMD. "
            + "The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks "
            + "for confirmation; --dry-run shows both tables. The request goes to the audit trail.")
    public static final class Remove extends TableChange {
        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/bbmd-remove/1";

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Remove(Context context) {
            super(context);
        }

        @Override
        public String schema() {
            return SCHEMA;
        }

        @Override
        List<BroadcastDistributionEntry> next(List<BroadcastDistributionEntry> now,
                List<BroadcastDistributionEntry> given) {
            List<BroadcastDistributionEntry> table = new ArrayList<>(now);
            for (BroadcastDistributionEntry e : given) {
                if (!table.removeIf(n -> n.address().equals(e.address()))) {
                    throw new CliException(ExitCode.USAGE, "the table does not have " + socket(e.address()));
                }
            }
            return table;
        }

        @Override
        public Integer call() throws BACnetException, InterruptedException {
            return change("remove");
        }
    }

    /** {@code bacnet bbmd set}. */
    @Command(name = "set", description = "Replace the broadcast distribution table of a BBMD. Give each BBMD of the network, this one too. "
            + "The CLI reads the table, then writes all of it: a change that somebody else makes in between is lost. Asks "
            + "for confirmation; --dry-run shows both tables. The request goes to the audit trail.")
    public static final class SetTable extends TableChange {
        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/bbmd-set/1";

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public SetTable(Context context) {
            super(context);
        }

        @Override
        public String schema() {
            return SCHEMA;
        }

        @Override
        List<BroadcastDistributionEntry> next(List<BroadcastDistributionEntry> now,
                List<BroadcastDistributionEntry> given) {
            return given;
        }

        @Override
        public Integer call() throws BACnetException, InterruptedException {
            return change("set");
        }
    }

    /** {@code bacnet bbmd unregister}. */
    @Command(name = "unregister", description = "Delete a foreign device from the table of a BBMD "
            + "(Delete-Foreign-Device-Table-Entry). The device then gets no broadcasts until it registers again. Asks "
            + "for confirmation; --dry-run shows the request and sends nothing. The request goes to the audit trail.")
    public static final class Unregister extends BaseCommand {
        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/bbmd-unregister/1";
        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "ADDRESS[:PORT]",
                description = "The IPv4 address of the BBMD, and its UDP port when it is not 47808.")
        private String address;

        @Parameters(index = "1", paramLabel = "DEVICE-ADDRESS[:PORT]",
                description = "The foreign device, as 'bacnet bbmd show' gives it.")
        private String foreign;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Unregister(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "bbmd unregister");
            gate.checkAllowed();
            OutputFormat format = context.format("bbmd unregister", OUTPUTS);
            InetSocketAddress bbmd = Addresses.socket(address, 47_808, "ADDRESS");
            InetSocketAddress entry = Addresses.socket(foreign, 47_808, "DEVICE-ADDRESS");
            Announcement a = new Announcement(socket(bbmd), Optional.of(BACnetAddress.ip(bbmd)),
                    "delete-foreign-device-table-entry", Map.of("foreignDevice", socket(entry)),
                    "delete the foreign device " + socket(entry) + " from the table of the BBMD " + socket(bbmd));
            Session session = context.session();
            SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(session.client()
                    .deleteForeignDeviceEntry(bbmd, entry)));
            Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
            return ExitCode.SUCCESS.code();
        }
    }

    /**
     * {@code bacnet bbmd run}: a BBMD on this computer, for a test network, until Ctrl+C or the end of
     * {@code --duration}. It reports each foreign device that registers or goes.
     */
    @Command(name = "run", description = "Run a BBMD on this computer, for a test network, until Ctrl+C. It forwards "
            + "broadcasts between its subnet, the BBMDs of --peer and the foreign devices that register, and reports "
            + "each foreign device that registers or goes. Nobody can change its tables from the network. BACnet/IP "
            + "has no authentication: do not run it on a site network.")
    public static final class Run extends BaseCommand {

        /** The schema of the JSON lines. */
        public static final String SCHEMA = "bacnet-cli/bbmd-run/1";
        /** The most entries of {@code --peer}: the table holds at most 128 entries, this BBMD too. */
        public static final int MAX_PEERS = 127;
        /** The most entries of {@code --allow-foreign}. */
        public static final int MAX_ALLOW = 32;

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSONL);
        private static final InetAddress ALL_ONES = Addresses.literal("255.255.255.255", "mask");

        @Option(names = "--peer", paramLabel = "ADDRESS[:PORT][/MASK]",
                description = "Another BBMD of the BACnet network, for the broadcast distribution table. The mask is "
                        + "255.255.255.255 by default: the BBMD sends to the peer, which forwards to its subnet. "
                        + "Repeat it for each peer, at most 127.")
        private List<String> peers = new ArrayList<>();

        @Option(names = "--foreign-devices", paramLabel = "N",
                description = "The most foreign devices registered at the same time, 0 to 128. 0 registers none. "
                        + "Default: 16.")
        private int foreignDevices = 16;

        @Option(names = "--allow-foreign", paramLabel = "ADDRESS[/BITS]",
                description = "Register foreign devices only from this IPv4 address or network, such as "
                        + "192.0.2.0/24. Repeat it, at most 32. Default: any sender.")
        private List<String> allowForeign = new ArrayList<>();

        @Option(names = "--max-broadcasts", paramLabel = "N",
                description = "The most broadcasts that the BBMD forwards each second, 1 to 10000. Default: 100.")
        private int maxBroadcasts = BbmdSettings.DEFAULT_BROADCASTS_PER_SECOND;

        @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
                description = "Stop after this time, 1s to 30d. Default: run until Ctrl+C.")
        private Duration duration;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Run(Context context) {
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
        public Integer call() throws InterruptedException {
            OutputFormat format = context.format("bbmd run", OUTPUTS);
            if (foreignDevices < 0 || foreignDevices > 128) {
                throw new CliException(ExitCode.USAGE, "--foreign-devices: must be 0 to 128");
            }
            if (maxBroadcasts < 1 || maxBroadcasts > 10_000) {
                throw new CliException(ExitCode.USAGE, "--max-broadcasts: must be 1 to 10000");
            }
            if (peers.size() > MAX_PEERS) {
                throw new CliException(ExitCode.USAGE, "--peer: at most " + MAX_PEERS + " peers");
            }
            if (allowForeign.size() > MAX_ALLOW) {
                throw new CliException(ExitCode.USAGE, "--allow-foreign: at most " + MAX_ALLOW + " entries");
            }
            if (!allowForeign.isEmpty() && foreignDevices == 0) {
                throw new CliException(ExitCode.USAGE, "--allow-foreign goes with --foreign-devices 1 or more");
            }
            if (duration != null && !Durations.within(duration, Limits.MIN_SIM_DURATION, Limits.MAX_SIM_DURATION)) {
                throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
            }
            NetworkSettings network = context.session().network();
            if (network.secureConnect().isPresent()) {
                throw new CliException(ExitCode.USAGE, "a BBMD is a BACnet/IP function: remove the BACnet/SC "
                        + "settings (--sc-profile, or secure-connect in the site profile)");
            }
            if (network.foreignDevice().isPresent()) {
                throw new CliException(ExitCode.USAGE, "a BBMD does not register with another BBMD: remove --bbmd, "
                        + "or foreign-device in the site profile");
            }
            if (network.bind().filter(a -> a instanceof Inet4Address).isEmpty() && network.bind().isPresent()) {
                throw new CliException(ExitCode.USAGE, "a BBMD is BACnet/IP over IPv4: give an IPv4 --bind address");
            }
            BbmdSettings.Builder b = BbmdSettings.builder().maxBroadcastsPerSecond(maxBroadcasts);
            if (!peers.isEmpty()) {
                InetAddress own = network.bind().orElseThrow(() -> new CliException(ExitCode.USAGE,
                        "no network interface chosen: give --bind <address> or --site <profile>"));
                if (own.isAnyLocalAddress()) {
                    throw new CliException(ExitCode.USAGE, "--peer needs the address of this BBMD for the table: "
                            + "give --bind an address of this computer, not 0.0.0.0");
                }
                b.entry(BroadcastDistributionEntry.unicast(new InetSocketAddress(own, network.port())));
                for (String p : peers) {
                    b.entry(peer(p, "--peer"));
                }
            }
            if (foreignDevices > 0) {
                b.acceptForeignDevices(foreignDevices);
                if (!allowForeign.isEmpty()) {
                    List<Predicate<InetSocketAddress>> nets = new ArrayList<>();
                    for (String a : allowForeign) {
                        nets.add(network(a));
                    }
                    b.foreignDeviceFilter(sender -> nets.stream().anyMatch(n -> n.test(sender)));
                }
            }
            BbmdSettings settings;
            try {
                settings = b.build();
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new CliException(ExitCode.USAGE, "the BBMD settings do not agree: "
                        + Text.oneLine(e.getMessage()));
            }
            BACnetNode node;
            try {
                node = context.host().network().builder(network).bbmd(settings)
                        .diagnosticListener(context::libraryEvent).build();
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new CliException(ExitCode.USAGE, "the network settings do not agree: "
                        + Text.oneLine(e.getMessage()));
            }
            CountDownLatch stop = new CountDownLatch(1);
            CountDownLatch ended = new CountDownLatch(1);
            Runnable unhook = context.host().onShutdown("bacnet-bbmd-stop", () -> {
                stop.countDown();
                Stops.awaitEnd(ended); // the command writes "stopped" and closes the node
                node.close();
            });
            try {
                try {
                    node.start();
                } catch (com.monindo.protocol.bacnet.BACnetTransportException e) {
                    throw new CliException(ExitCode.NO_ANSWER, "the BBMD cannot start: "
                            + Text.oneLine(e.getMessage()));
                }
                String where = node.localAddress().map(a -> a.getAddress().getHostAddress() + ":" + a.getPort())
                        .orElse("?");
                context.note("bbmd: running on " + where + "; broadcast distribution table: "
                        + node.broadcastDistributionTable().size() + " entries; foreign devices: "
                        + (foreignDevices == 0 ? "none" : "up to " + foreignDevices
                        + (allowForeign.isEmpty() ? " from any sender" : " from " + String.join(", ", allowForeign)))
                        + ". For a test network only: BACnet/IP has no authentication. Stop with Ctrl+C.");
                event(format, "started", where, null);
                Set<String> registered = new LinkedHashSet<>();
                long end = duration == null ? Long.MAX_VALUE : System.nanoTime() + duration.toNanos();
                while (!stop.await(Math.min(1000, Math.max(1, (end - System.nanoTime()) / 1_000_000)),
                        TimeUnit.MILLISECONDS) && System.nanoTime() < end) {
                    Map<String, ForeignDeviceEntry> now = new LinkedHashMap<>();
                    for (ForeignDeviceEntry e : node.foreignDeviceTable()) {
                        now.put(e.address().getAddress().getHostAddress() + ":" + e.address().getPort(), e);
                    }
                    for (Map.Entry<String, ForeignDeviceEntry> e : now.entrySet()) {
                        if (registered.add(e.getKey())) {
                            event(format, "registered", e.getKey(), e.getValue().timeToLive().toSeconds());
                        }
                    }
                    for (String a : List.copyOf(registered)) {
                        if (!now.containsKey(a)) {
                            registered.remove(a);
                            event(format, "removed", a, null);
                        }
                    }
                }
                event(format, "stopped", where, null);
            } finally {
                unhook.run();
                node.close();
                ended.countDown();
            }
            return ExitCode.SUCCESS.code();
        }

        private void event(OutputFormat format, String event, String address, Long ttl) {
            String time = context.host().clock().instant().toString();
            if (format == OutputFormat.JSONL) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("schema", SCHEMA);
                m.put("time", time);
                m.put("event", event);
                m.put("address", address);
                m.put("ttl", ttl);
                context.println(Json.write(m, false));
            } else {
                context.println(time + "  " + event + "  " + address + (ttl == null ? "" : "  ttl " + ttl + "s"));
            }
        }

        static BroadcastDistributionEntry peer(String text, String what) {
            int slash = text.indexOf('/');
            InetSocketAddress a = Addresses.socket(slash < 0 ? text : text.substring(0, slash), 47_808, what);
            if (!(a.getAddress() instanceof Inet4Address)) {
                throw new CliException(ExitCode.USAGE, what + ": '" + Text.escape(text) + "' is not an IPv4 address");
            }
            InetAddress mask = slash < 0 ? ALL_ONES : Addresses.literal(text.substring(slash + 1), what + " mask");
            try {
                return new BroadcastDistributionEntry(a, mask);
            } catch (IllegalArgumentException e) {
                throw new CliException(ExitCode.USAGE, what + ": '" + Text.escape(text) + "': "
                        + Text.oneLine(e.getMessage()));
            }
        }

        /** An IPv4 address or network, {@code a.b.c.d[/bits]}, as a test of a sender. */
        static Predicate<InetSocketAddress> network(String text) {
            int slash = text.indexOf('/');
            InetAddress base = Addresses.literal(slash < 0 ? text : text.substring(0, slash), "--allow-foreign");
            if (!(base instanceof Inet4Address)) {
                throw new CliException(ExitCode.USAGE, "--allow-foreign: '" + Text.escape(text)
                        + "' is not an IPv4 address or network");
            }
            int bits = 32;
            if (slash >= 0) {
                String n = text.substring(slash + 1);
                if (!n.matches("[0-9]{1,2}") || Integer.parseInt(n) > 32) {
                    throw new CliException(ExitCode.USAGE, "--allow-foreign: '" + Text.escape(text)
                            + "': the prefix length is 0 to 32");
                }
                bits = Integer.parseInt(n);
            }
            int mask = bits == 0 ? 0 : -1 << (32 - bits);
            int net = toInt(base) & mask;
            return sender -> sender.getAddress() instanceof Inet4Address v4 && (toInt(v4) & mask) == net;
        }

        private static int toInt(InetAddress a) {
            byte[] b = a.getAddress();
            return (b[0] & 0xff) << 24 | (b[1] & 0xff) << 16 | (b[2] & 0xff) << 8 | (b[3] & 0xff);
        }
    }
}
