package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.Threads;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.output.EventLines;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.server.WritePolicy;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * A running simulation: one device of an EDE set, or every device of the set behind a gateway. It writes one line for
 * each fact: the start, the mode, each import issue, each device, the write policy, the generator, each diagnostic
 * event, the stop. No line holds text of the set or of a peer, except escaped event details.
 *
 * <p>{@link #close()} stops it. Thread-safe. The caller writes the {@code running:} line itself, after it has
 * registered the shutdown hook that closes the simulation: a stop request after that line always closes it.
 */
public final class Simulation implements AutoCloseable {

    /** The range of an analog input that has no Min_Pres_Value and Max_Pres_Value. */
    static final double DEFAULT_MIN = 0;
    /** The range of an analog input that has no Min_Pres_Value and Max_Pres_Value. */
    static final double DEFAULT_MAX = 100;

    private final Consumer<String> out;
    private final EventLines eventLines;
    private final List<Runnable> closers = new ArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    /** One thread for the callbacks of every node, so that close can wait for the last event before "stopped". */
    private final ExecutorService events = Executors.newSingleThreadExecutor(Threads.daemon("bacnet-sim-events"));
    private volatile ScheduledExecutorService scheduler;
    private volatile AnalogSteps steps;
    /** The objects that a server refused, for the report. */
    private final List<String> refused = new ArrayList<>();

    private Simulation(Consumer<String> out) {
        this.out = out;
        this.eventLines = new EventLines(out);
    }

    /**
     * Builds and starts the nodes and the servers. Nothing stays open when this throws.
     *
     * @param devices the devices of the set, imported; one device without a gateway
     * @param settings what to simulate
     * @param network makes the node of the local network
     * @param networkSettings the settings of the local network
     * @param out receives each line; called from several threads, one line at a time
     * @return the running simulation
     * @throws CliException with {@link ExitCode#INTERNAL} if a node or a server cannot start, with
     *         {@link ExitCode#USAGE} if the network settings do not agree
     */
    public static Simulation start(List<SimDevice> devices, SimSettings settings, Network network,
            NetworkSettings networkSettings, Consumer<String> out) {
        Objects.requireNonNull(devices, "devices");
        Simulation s = new Simulation(Objects.requireNonNull(out, "out"));
        boolean started = false;
        try {
            s.open(devices, settings, network, networkSettings);
            started = true;
        } finally {
            if (!started) {
                s.close();
            }
        }
        return s;
    }

    /**
     * The generator of the analog inputs.
     *
     * @return the generator, or empty without {@code --generator}
     */
    Optional<AnalogSteps> steps() {
        return Optional.ofNullable(steps);
    }

    private void open(List<SimDevice> devices, SimSettings settings, Network network, NetworkSettings ns) {
        List<BACnetServer> servers = new ArrayList<>();
        BACnetNode first;
        if (settings.gateway().isEmpty()) {
            SimDevice d = devices.get(0);
            BACnetNode.Builder node = identity(build(network, ns), d.instance(),
                    settings.name().or(d::name).orElseThrow(), d.model(), settings);
            d.description().ifPresent(node::description);
            first = node(node);
            servers.add(device(first, d, settings, b -> SecurePort.add(b, ns, OptionalInt.empty())));
        } else {
            SimSettings.Gateway g = settings.gateway().get();
            VirtualNetwork virtual = VirtualNetwork.builder(g.virtualNetwork()).build();
            closers.add(virtual::close);
            first = node(identity(build(network, ns).networkNumber(g.network()).routeTo(virtual),
                    settings.instance(), g.name(), devices.isEmpty() ? SimSettings.MODEL_NAME
                            : devices.get(0).model(), settings));
            BACnetServer.Builder own = BACnetServer.builder().node(first).diagnosticListener(eventLines::event);
            SecurePort.add(own, ns, OptionalInt.of(g.network()));
            BACnetServer gateway = own.build();
            closers.add(gateway::close);
            startServer(gateway, settings.instance());
            for (SimDevice d : devices) {
                BACnetNode.Builder node = identity(BACnetNode.builder().virtualNetwork(virtual), d.instance(),
                        d.name().orElse("device " + d.instance()), d.model(), settings);
                d.description().ifPresent(node::description);
                servers.add(device(node(node), d, settings, b -> { }));
            }
        }
        report(devices, settings, ns, first.localAddress());
        settings.generator().ifPresent(kind -> startGenerator(kind, settings, devices, servers));
        eventLines.release();
    }

    private static BACnetNode.Builder build(Network network, NetworkSettings ns) {
        try {
            return network.builder(ns);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: " + Text.oneLine(e.getMessage()));
        }
    }

    private BACnetNode node(BACnetNode.Builder builder) {
        BACnetNode n;
        try {
            n = builder.build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: " + Text.oneLine(e.getMessage()));
        }
        closers.add(n::close);
        return n;
    }

    private BACnetNode.Builder identity(BACnetNode.Builder node, int instance, String name, String model,
            SimSettings settings) {
        return node.device(instance, name).vendor(settings.vendorId(), SimSettings.VENDOR_NAME)
                .modelName(model).diagnosticListener(eventLines::event)
                .anomalyReports(settings.anomalyReports()).callbackExecutor(events);
    }

    /** Builds and starts the server of one device of the set, with its objects, write policy, store and port. */
    private BACnetServer device(BACnetNode node, SimDevice d, SimSettings settings,
            Consumer<BACnetServer.Builder> port) {
        BACnetServer.Builder builder = BACnetServer.builder().node(node).diagnosticListener(eventLines::event);
        SimAlarms alarms = settings.alarms();
        OptionalInt gateway = settings.gateway().map(g -> OptionalInt.of(g.network())).orElseGet(OptionalInt::empty);
        WritePolicy recipients = from(alarms.recipientsFrom(), gateway);
        WritePolicy others = from(settings.allowWrite(), gateway);
        builder.writePolicy(w -> (isRecipients(w.property().property()) ? recipients : others).permits(w));
        builder.listElementPolicy(c -> (isRecipients(c.property().property()) ? alarms.recipientsFrom()
                : settings.allowWrite()).permits(c.peer(), gateway));
        if (!alarms.acknowledgeFrom().isEmpty()) {
            builder.alarmAcknowledgementPolicy(a -> alarms.acknowledgeFrom().permits(a.peer(), gateway));
        }
        Set<ObjectIdentifier> commanded = d.objects().stream().filter(o -> o.eventReporting()
                .filter(r -> r.eventType().equals(EventType.COMMAND_FAILURE)).isPresent()
                && !o.identifier().type().equals(ObjectType.EVENT_ENROLLMENT)).map(LocalObject::identifier)
                .collect(Collectors.toUnmodifiableSet());
        AtomicReference<BACnetServer> self = new AtomicReference<>();
        if (!commanded.isEmpty()) {
            builder.writeListener(w -> {
                if (commanded.contains(w.object())) {
                    follow(self.get(), w.object());
                }
            });
            builder.scheduledWriteListener(w -> {
                if (w.failure().isEmpty() && commanded.contains(w.target().objectIdentifier())) {
                    follow(self.get(), w.target().objectIdentifier());
                }
            });
        }
        settings.stateDir().ifPresent(dir -> builder.stateStore(new FileStateStore(dir, d.instance())));
        port.accept(builder);
        BACnetServer server = builder.build();
        closers.add(server::close);
        self.set(server);
        try {
            for (LocalObject o : SimDevice.withClasses(d, alarms)) {
                add(server, d.instance(), o);
            }
            commanded.forEach(o -> follow(server, o));
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.INTERNAL, "device " + d.instance() + ": an object is refused: "
                    + Text.oneLine(e.getMessage()));
        }
        startServer(server, d.instance());
        return server;
    }

    /** Adds an object. An Event Enrollment that the server refuses is left out: its settings are those of a device. */
    private void add(BACnetServer server, int device, LocalObject o) {
        try {
            server.addObject(o);
        } catch (IllegalArgumentException e) {
            if (!o.identifier().type().equals(ObjectType.EVENT_ENROLLMENT)) {
                throw e;
            }
            refused.add("device " + device + " " + Values.object(o.identifier()) + ": refused: "
                    + Text.oneLine(e.getMessage()));
        }
    }

    /** The simulated equipment follows each command at once. */
    private static void follow(BACnetServer server, ObjectIdentifier object) {
        server.updateFeedbackValue(object, server.presentValue(object));
    }

    private static WritePolicy from(Requesters who, OptionalInt gateway) {
        return who.isEmpty() ? WritePolicy.denyAll() : w -> who.permits(w.peer(), gateway);
    }

    private static boolean isRecipients(PropertyIdentifier p) {
        return p.equals(PropertyIdentifier.RECIPIENT_LIST) || p.equals(PropertyIdentifier.SUBSCRIBED_RECIPIENTS);
    }

    private static void startServer(BACnetServer server, int instance) {
        try {
            server.start();
        } catch (BACnetTransportException e) {
            throw new CliException(ExitCode.INTERNAL, "device " + instance + " cannot start: "
                    + Text.oneLine(e.getMessage()));
        } catch (UncheckedIOException e) {
            throw new CliException(ExitCode.INTERNAL, "device " + instance + " cannot start: "
                    + Text.oneLine(String.valueOf(e.getCause().getMessage())));
        }
    }

    private void report(List<SimDevice> devices, SimSettings settings, NetworkSettings ns,
            Optional<InetSocketAddress> local) {
        if (ns.secureConnect().isPresent()) {
            out.accept("start: BACnet/SC, hub " + ns.secureConnect().get().primaryHub());
        } else if (ns.bind().isPresent()) {
            out.accept("start: bind " + ns.bind().get().getHostAddress() + ", port "
                    + local.map(InetSocketAddress::getPort).orElse(ns.port()) + ", broadcast "
                    + ns.broadcast().map(InetAddress::getHostAddress).orElse("of the interface")
                    + (ns.broadcastPort().isPresent() ? ", broadcast port " + ns.broadcastPort().getAsInt() : ""));
        } else {
            out.accept("start: a link in memory");
        }
        out.accept(settings.gateway().map(g -> "mode: gateway " + settings.instance() + " on network " + g.network()
                + ", devices on virtual network " + g.virtualNetwork()).orElse("mode: device " + settings.instance()));
        for (SimDevice d : devices) {
            for (String issue : d.issues()) {
                out.accept("issue: " + issue);
            }
            boolean named = settings.gateway().isEmpty() || d.name().isPresent();
            out.accept("device " + d.instance() + ": " + d.objects().size() + " objects, " + d.issues().size()
                    + " issues" + (named ? "" : ", no Device row: named \"device " + d.instance() + "\""));
        }
        refused.forEach(r -> out.accept("issue: " + r));
        out.accept("writes: " + settings.allowWrite().text());
        long sources = devices.stream().flatMap(d -> d.objects().stream()).filter(o -> o.eventReporting().isPresent())
                .count();
        if (sources > 0) {
            SimAlarms a = settings.alarms();
            List<String> to = new ArrayList<>(a.sendTo().stream().map(Recipients::text).toList());
            if (a.keepRecipients()) {
                to.add("the recipients of the snapshot");
            }
            out.accept("alarms: " + sources + (sources == 1 ? " object reports" : " objects report") + " events, sent to "
                    + (to.isEmpty() ? "nobody" : String.join(", ", to)));
            out.accept("acknowledgements: " + a.acknowledgeFrom().text() + "; changes of the recipients: "
                    + a.recipientsFrom().text());
        }
        settings.stateDir().ifPresent(dir -> out.accept("state: " + dir.toAbsolutePath()));
    }

    /** One generator for the analog inputs of every device; its thread is the only one that steps it. */
    private void startGenerator(Generator kind, SimSettings settings, List<SimDevice> devices,
            List<BACnetServer> servers) {
        AnalogSteps g = new AnalogSteps(kind, settings.seed(), settings.replay());
        for (int i = 0; i < devices.size(); i++) {
            BACnetServer server = servers.get(i);
            for (LocalObject object : devices.get(i).objects()) {
                ObjectIdentifier id = object.identifier();
                if (!id.type().equals(ObjectType.ANALOG_INPUT)) {
                    continue;
                }
                double min = DEFAULT_MIN;
                double max = DEFAULT_MAX;
                if (object.minPresValue().isPresent() && object.maxPresValue().isPresent()
                        && object.minPresValue().get() <= object.maxPresValue().get()) {
                    min = object.minPresValue().get();
                    max = object.maxPresValue().get();
                }
                double start = server.presentValue(id) instanceof BACnetValue.Real r ? r.value() : min;
                g.add(min, max, start, v -> server.updatePresentValue(id, new BACnetValue.Real((float) v)));
            }
        }
        steps = g;
        ScheduledExecutorService s = Executors.newSingleThreadScheduledExecutor(Threads.daemon("bacnet-sim-generator"));
        scheduler = s;
        long period = settings.period().toMillis();
        s.scheduleAtFixedRate(g::step, period, period, TimeUnit.MILLISECONDS);
        out.accept("generator: " + kind + (kind == Generator.REPLAY ? " of " + settings.replay().size() + " values"
                : "") + " on " + g.size() + " analog inputs, every "
                + com.monindo.protocol.bacnet.cli.config.Durations.format(settings.period()));
    }

    /**
     * Stops the generator, closes the servers and the nodes in the reverse order of their start, writes their last
     * events, then writes {@code stopped}. Idempotent.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        ScheduledExecutorService s = scheduler;
        if (s != null) {
            s.shutdownNow();
            Threads.await(s);
        }
        for (int i = closers.size() - 1; i >= 0; i--) {
            closers.get(i).run();
        }
        events.shutdown();
        Threads.await(events);
        eventLines.release();
        out.accept("stopped");
    }
}
