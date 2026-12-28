package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.cli.sim.Generator;
import com.monindo.protocol.bacnet.cli.sim.Replay;
import com.monindo.protocol.bacnet.cli.sim.Requesters;
import com.monindo.protocol.bacnet.cli.sim.SimAlarms;
import com.monindo.protocol.bacnet.cli.sim.SimDevice;
import com.monindo.protocol.bacnet.cli.sim.SnapshotObjects;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.cli.sim.SimSettings;
import com.monindo.protocol.bacnet.cli.sim.Simulation;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeWarning;
import com.monindo.protocol.bacnet.server.EdeDevice;
import com.monindo.protocol.bacnet.server.EdeImport;
import com.monindo.protocol.bacnet.server.EdeImportException;
import com.monindo.protocol.bacnet.server.EdeImportOptions;
import com.monindo.protocol.bacnet.type.Recipient;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet sim}: devices of an EDE set on the network, for tests. */
@Command(name = "sim", description = "Simulate the devices of an EDE set or of a snapshot on the network, for tests: "
        + "one device, or every device of the set behind a gateway. The values come from the set; --generator changes "
        + "the analog inputs. Writes are refused unless --allow-write names the requesters. BACnet/IP has no authentication: "
        + "run it on a test network only. It runs until Ctrl+C, or for --duration.")
public final class SimCommand extends BaseCommand {

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE);
    /** The most recipients of {@code --notify}. */
    private static final int MAX_NOTIFY = 8;

    @Option(names = "--ede", paramLabel = "DIR",
            description = "The directory of the EDE files. Not with --from.")
    private Path dir;

    @Option(names = "--prefix", paramLabel = "PREFIX",
            description = "With --ede: the prefix of the file names, as in PREFIX_EDE.csv.")
    private String prefix;

    @Option(names = "--from", paramLabel = "SNAPSHOT",
            description = "A file written by 'bacnet snapshot': its analog, binary and multi-state objects with "
                    + "their alarms, its schedules and calendars, and its event objects, with the properties that the simulation can publish. Not "
                    + "with --ede.")
    private Path from;

    @ArgGroup(exclusive = true, multiplicity = "1")
    private Mode mode;

    @Option(names = "--name", paramLabel = "TEXT",
            description = "With --device: the device name. Default: the name of its Device row.")
    private String name;

    @Option(names = "--charset", paramLabel = "NAME", description = "The character set of the files. Default: UTF-8.")
    private String charset;

    @Option(names = "--strict", description = "Refuse the set at the first row or column that cannot be kept.")
    private boolean strict;

    @Option(names = "--max-devices", paramLabel = "N",
            description = "The most devices in the set, 1 to 1000. Default: 1000.")
    private Integer maxDevices;

    @Option(names = "--max-objects", paramLabel = "N",
            description = "The most rows of one device, 1 to 10000. Default: 10000.")
    private Integer maxObjects;

    @Option(names = "--allow-write", paramLabel = "ADDRESS",
            description = "Permit writes from this IP address; repeat it, at most 32 times. On a BACnet/SC network, "
                    + "secure-connect permits every node of the hub. Default: every write is refused.")
    private List<String> allowWrite = new ArrayList<>();

    @Option(names = "--notify", paramLabel = "RECIPIENT",
            description = "Send the alarms to this recipient: device:INSTANCE, an IPv4 address with an optional port, or "
                    + "net:NETWORK:MAC; repeat it, at most 8 times. Default: the alarms are sent to nobody.")
    private List<String> notify = new ArrayList<>();

    @Option(names = "--keep-recipients",
            description = "With --from: also send the alarms to the recipients of the snapshot. They can be the real "
                    + "supervisors of the site: do it only on a separate network. A broadcast recipient is left out.")
    private boolean keepRecipients;

    @Option(names = "--allow-ack", paramLabel = "ADDRESS",
            description = "Permit the acknowledgement of alarms from this IP address, or secure-connect, as for "
                    + "--allow-write; repeat it, at most 32 times. Default: refused.")
    private List<String> allowAck = new ArrayList<>();

    @Option(names = "--allow-recipients", paramLabel = "ADDRESS",
            description = "Permit changes of the recipients of the alarms from this IP address, or secure-connect, as "
                    + "for --allow-write; repeat it, at most 32 times. Default: refused, also with --allow-write.")
    private List<String> allowRecipients = new ArrayList<>();

    @Option(names = "--accept-events",
            description = "With --from: let the Event Logs and the Notification Forwarders take the event notifications "
                    + "of other devices. Default: only those of their own device.")
    private boolean acceptEvents;

    @Option(names = "--vendor-id", paramLabel = "N",
            description = "The vendor identifier of the devices, 0 to 65535. Default: 999.")
    private Integer vendorId;

    @Option(names = "--generator", paramLabel = "KIND", completionCandidates = GeneratorNames.class,
            description = "Change the present value of each analog input at each period: ramp, walk, sine, square, "
                    + "or replay:FILE to play the values of a file of 'bacnet trend --output csv' again and again. "
                    + "Default: the values stay.")
    private String generator;

    /** The names of the generators, for the completion. */
    static final class GeneratorNames implements Iterable<String> {
        @Override
        public java.util.Iterator<String> iterator() {
            return List.of("ramp", "walk", "sine", "square", "replay:").iterator();
        }
    }

    @Option(names = "--period", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "The period of the generator, 1s to 1h. Default: 5s.")
    private Duration period;

    @Option(names = "--seed", paramLabel = "N", description = "The start of the walk sequence. Default: 1.")
    private Long seed;

    @Option(names = "--state-dir", paramLabel = "DIR",
            description = "Keep the accepted writes in DIR/<instance>.state.json across restarts.")
    private Path stateDir;

    @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "Stop after this time, 1s to 30d. Default: run until Ctrl+C.")
    private Duration duration;

    /** One device, or a gateway. */
    static final class Mode {
        @Option(names = "--device", paramLabel = "INSTANCE", description = "The device of the set to simulate.")
        private Integer device;

        @ArgGroup(exclusive = false)
        private GatewayOptions gateway;
    }

    /** The options of the gateway mode. */
    static final class GatewayOptions {
        @Option(names = "--gateway", required = true, paramLabel = "INSTANCE",
                description = "Simulate every device of the set behind a gateway device with this instance.")
        private int instance;

        @Option(names = "--network", required = true, paramLabel = "N",
                description = "With --gateway: the number of the network of the gateway, 1 to 65534.")
        private int network;

        @Option(names = "--virtual-network", required = true, paramLabel = "N",
                description = "With --gateway: the number of the network of the devices, 1 to 65534.")
        private int virtualNetwork;

        @Option(names = "--gateway-name", paramLabel = "TEXT",
                description = "With --gateway: the name of the gateway device. Default: EDE gateway, or Snapshot "
                        + "gateway with --from.")
        private String name;
    }

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public SimCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() throws InterruptedException {
        context.format("sim", OUTPUTS);
        if ((dir == null) == (from == null)) {
            throw new CliException(ExitCode.USAGE, "give --ede with --prefix, or --from, not both");
        }
        if (dir != null && prefix == null) {
            throw new CliException(ExitCode.USAGE, "--ede needs --prefix");
        }
        if (from != null && (prefix != null || charset != null || strict)) {
            throw new CliException(ExitCode.USAGE, "--prefix, --charset and --strict go with --ede");
        }
        SimSettings settings = settings();
        if (stateDir != null && !Files.isDirectory(stateDir)) {
            throw new CliException(ExitCode.USAGE, "--state-dir: " + stateDir + " is not a directory");
        }
        List<SimDevice> devices;
        if (from != null) {
            devices = fromSnapshot(Snapshots.read(context, from), settings);
        } else {
            EdeSet set = EdeCheckCommand.read(dir, prefix, EdeCheckCommand.charset(charset), strict);
            for (EdeWarning w : set.warnings()) {
                context.println("warning: " + w);
            }
            devices = importSet(set, settings).stream().map(SimDevice::of).toList();
        }
        NetworkSettings network = context.session().network();
        Simulation simulation = Simulation.start(devices, settings, context.host().network(), network,
                context::println);
        CountDownLatch stop = new CountDownLatch(1);
        Runnable unhook = context.host().onShutdown("bacnet-sim-stop", () -> {
            simulation.close();
            stop.countDown();
        });
        context.println("running: stop with Ctrl+C");
        try {
            if (duration == null) {
                stop.await();
            } else if (!stop.await(duration.toMillis(), TimeUnit.MILLISECONDS)) {
                context.trace("the duration of " + Durations.format(duration) + " is over");
            }
        } finally {
            unhook.run();
            simulation.close();
        }
        return ExitCode.SUCCESS.code();
    }

    private SimSettings settings() {
        if (duration != null && !Durations.within(duration, Limits.MIN_SIM_DURATION, Limits.MAX_SIM_DURATION)) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
        }
        Duration p = period == null ? Limits.SIM_PERIOD : period;
        if (!Durations.within(p, Limits.MIN_SIM_PERIOD, Limits.MAX_SIM_PERIOD)) {
            throw new CliException(ExitCode.USAGE, "--period: must be 1s to 1h");
        }
        if ((period != null || seed != null) && generator == null) {
            throw new CliException(ExitCode.USAGE, "--period and --seed need --generator");
        }
        Optional<Generator> kind = Optional.empty();
        List<Double> replay = List.of();
        if (generator != null) {
            if (generator.startsWith("replay:")) {
                kind = Optional.of(Generator.REPLAY);
                replay = Replay.values(context.host().directory().resolve(generator.substring("replay:".length())));
            } else {
                kind = Optional.of(switch (generator) {
                    case "ramp" -> Generator.RAMP;
                    case "walk" -> Generator.WALK;
                    case "sine" -> Generator.SINE;
                    case "square" -> Generator.SQUARE;
                    default -> throw new CliException(ExitCode.USAGE, "--generator: ramp, walk, sine, square or "
                            + "replay:FILE");
                });
            }
        }
        Requesters allowed = requesters(allowWrite, "--allow-write");
        if (from == null && (keepRecipients || acceptEvents)) {
            throw new CliException(ExitCode.USAGE, "--keep-recipients and --accept-events go with --from");
        }
        if (notify.size() > MAX_NOTIFY) {
            throw new CliException(ExitCode.USAGE, "--notify: at most " + MAX_NOTIFY + " recipients");
        }
        List<Recipient> recipients = new ArrayList<>();
        for (String n : notify) {
            Recipient r = Recipients.parse(n).orElseThrow(() -> new CliException(ExitCode.USAGE, "--notify: give "
                    + Recipients.FORMS));
            if (Recipients.isBroadcast(r)) {
                throw new CliException(ExitCode.USAGE, "--notify: " + Text.escape(n) + " is a broadcast or a multicast "
                        + "address");
            }
            recipients.add(r);
        }
        SimAlarms alarms = new SimAlarms(recipients, keepRecipients, requesters(allowAck, "--allow-ack"),
                requesters(allowRecipients, "--allow-recipients"), acceptEvents);
        int vendor = vendorId == null ? 999 : vendorId;
        if (vendor < 0 || vendor > 65_535) {
            throw new CliException(ExitCode.USAGE, "--vendor-id: must be 0 to 65535");
        }
        Optional<SimSettings.Gateway> gateway = Optional.empty();
        int instance;
        if (mode.gateway != null) {
            GatewayOptions g = mode.gateway;
            instance = g.instance;
            network("--network", g.network);
            network("--virtual-network", g.virtualNetwork);
            if (g.network == g.virtualNetwork) {
                throw new CliException(ExitCode.USAGE, "--network and --virtual-network must differ");
            }
            if (name != null) {
                throw new CliException(ExitCode.USAGE, "--name goes with --device; the gateway takes --gateway-name");
            }
            String gatewayName = g.name != null ? g.name : from != null ? "Snapshot gateway" : "EDE gateway";
            gateway = Optional.of(new SimSettings.Gateway(gatewayName, g.network, g.virtualNetwork));
        } else {
            instance = mode.device;
        }
        if (instance < 0 || instance > 4_194_302) {
            throw new CliException(ExitCode.USAGE, "the device instance must be 0 to 4194302");
        }
        return new SimSettings(instance, Optional.ofNullable(name), gateway, allowed, vendor,
                kind, p, seed == null ? 1 : seed, Optional.ofNullable(stateDir),
                context.options().anomalyReports(), alarms, replay);
    }

    /** The requesters of an option: IP addresses, or the word for the nodes of the BACnet/SC hub. */
    private Requesters requesters(List<String> texts, String option) {
        if (texts.size() > Limits.MAX_ALLOW_WRITE) {
            throw new CliException(ExitCode.USAGE, option + ": at most " + Limits.MAX_ALLOW_WRITE + " addresses");
        }
        List<InetAddress> out = new ArrayList<>();
        boolean hub = false;
        for (String a : texts) {
            if (Requesters.HUB.equals(a.strip())) {
                hub = true;
                continue;
            }
            InetAddress address = Addresses.literal(a, option);
            if (!out.contains(address)) {
                out.add(address);
            }
        }
        boolean secure = context.session().network().secureConnect().isPresent();
        if (hub && !secure) {
            throw new CliException(ExitCode.USAGE, option + ": " + Requesters.HUB + " needs a BACnet/SC network");
        }
        if (secure && !out.isEmpty()) {
            throw new CliException(ExitCode.USAGE, option + ": a node of a BACnet/SC hub has no IP address: give "
                    + Requesters.HUB + ", which permits every node of the hub");
        }
        return new Requesters(out, hub);
    }

    private static void network(String option, int n) {
        if (n < 1 || n > 65_534) {
            throw new CliException(ExitCode.USAGE, option + ": must be 1 to 65534");
        }
    }

    private List<SimDevice> fromSnapshot(Snapshot snapshot, SimSettings settings) {
        if (maxDevices != null || maxObjects != null) {
            throw new CliException(ExitCode.USAGE, "--max-devices and --max-objects go with --ede");
        }
        if (snapshot.devices().size() > Limits.SIM_DEVICES) {
            throw new CliException(ExitCode.USAGE, "the snapshot has more than " + Limits.SIM_DEVICES + " devices");
        }
        List<SimDevice> out = new ArrayList<>();
        if (settings.gateway().isEmpty()) {
            Snapshot.Device d = snapshot.devices().stream().filter(x -> x.instance() == settings.instance())
                    .findFirst().orElseThrow(() -> new CliException(ExitCode.USAGE, "the snapshot has no device "
                            + settings.instance()));
            out.add(SnapshotObjects.device(d, settings.alarms()));
            if (settings.name().isEmpty() && out.get(0).name().isEmpty()) {
                throw new CliException(ExitCode.USAGE, "device " + settings.instance() + " has no name in the "
                        + "snapshot: give --name");
            }
        } else {
            if (snapshot.devices().stream().anyMatch(d -> d.instance() == settings.instance())) {
                throw new CliException(ExitCode.USAGE, "--gateway: device " + settings.instance() + " is in the "
                        + "snapshot");
            }
            snapshot.devices().forEach(d -> out.add(SnapshotObjects.device(d, settings.alarms())));
        }
        if (out.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "the snapshot has no device");
        }
        return out;
    }

    private List<EdeDevice> importSet(EdeSet set, SimSettings settings) {
        int devices = maxDevices == null ? Limits.SIM_DEVICES : maxDevices;
        int objects = maxObjects == null ? Limits.SIM_OBJECTS : maxObjects;
        if (devices < 1 || devices > Limits.SIM_DEVICES) {
            throw new CliException(ExitCode.USAGE, "--max-devices: must be 1 to " + Limits.SIM_DEVICES);
        }
        if (objects < 1 || objects > Limits.SIM_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max-objects: must be 1 to " + Limits.SIM_OBJECTS);
        }
        EdeImportOptions options = EdeImportOptions.DEFAULT.withStrict(strict).withBounds(devices, objects);
        List<EdeDevice> result;
        try {
            result = settings.gateway().isEmpty()
                    ? List.of(EdeImport.device(set, settings.instance(), options))
                    : EdeImport.devices(set, options);
        } catch (EdeImportException e) {
            throw new CliException(ExitCode.USAGE, "the EDE set is refused: " + Text.oneLine(e.getMessage()));
        }
        if (result.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "the EDE set is refused: it has no device");
        }
        if (settings.gateway().isEmpty()) {
            if (settings.name().isEmpty() && result.get(0).name().isEmpty()) {
                throw new CliException(ExitCode.USAGE, "device " + settings.instance() + " has no Device row in the "
                        + "set: give --name");
            }
        } else if (result.stream().anyMatch(d -> d.instance() == settings.instance())) {
            throw new CliException(ExitCode.USAGE, "--gateway: device " + settings.instance() + " is in the set");
        }
        return result;
    }
}
