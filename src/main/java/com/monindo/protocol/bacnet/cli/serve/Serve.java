package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.Threads;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.http.HttpFetch;
import com.monindo.protocol.bacnet.cli.output.EventLines;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.cli.sim.SecurePort;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.VirtualNetwork;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.server.ServerLimits;
import com.monindo.protocol.bacnet.server.ServerStatistics;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A running {@code serve}: one device, or several devices behind a gateway, with the objects of the configuration
 * file, their sources and their writes. It writes one line for each fact: the start, the mode, each device, the write
 * rules, each change of Reliability, each failed {@code on-write} program, each diagnostic event, each reload, the
 * stop. No line holds text of a source or of a peer, except escaped details.
 *
 * <p>{@link #reload} applies a new configuration of the same devices and network without a restart.
 * {@link #close()} stops it. Thread-safe. The caller writes the {@code running:} line itself, after it has registered
 * the shutdown hook that closes it.
 */
public final class Serve implements AutoCloseable {

    /** The vendor name of the devices. */
    static final String VENDOR_NAME = "bacnet-cli";
    /** The model name of the devices. */
    static final String MODEL_NAME = "bacnet serve";
    /** The objects of a device beyond those of the file: the Device object and its Network Port objects. */
    private static final int OWN_OBJECTS = 16;
    /** How the library starts the message of a start without a hub; the tests of {@code sc} hold it. */
    private static final String NO_HUB = "no BACnet/SC hub connection";
    /** The error code at the end of a BACnet/SC network error. */
    private static final Pattern SC_ERROR = Pattern.compile("^BACnet/SC: .*\\(error ([0-9]{1,5})\\)$");

    private final Consumer<String> out;
    private final EventLines eventLines;
    private final boolean anomalyReports;
    private final List<Runnable> closers = new ArrayList<>();
    private final Map<Integer, BACnetServer> servers = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService events = Executors.newSingleThreadExecutor(Threads.daemon("bacnet-serve-events"));
    private final LongAdder reloads = new LongAdder();
    private final LongAdder reloadFailures = new LongAdder();
    private final Object reloading = new Object();
    /** Counted down at the first network error: the library reports it after it gives up, on another thread. */
    private final CountDownLatch networkError = new CountDownLatch(1);
    private volatile boolean certificateError;
    private volatile ServeConfig config;
    private volatile boolean secure;
    private volatile boolean hubAbsent;
    private Writes writes;
    private Feeds feeds;

    private Serve(ServeConfig config, Consumer<String> out, boolean anomalyReports) {
        this.config = config;
        this.out = out;
        this.eventLines = new EventLines(out);
        this.anomalyReports = anomalyReports;
    }

    /**
     * Builds and starts the nodes, the servers and the sources. Nothing stays open when this throws.
     *
     * @param config the configuration
     * @param network makes the node of the local network
     * @param networkSettings the settings of the local network
     * @param environment the environment of the CLI: the programs keep only {@code PATH}, {@code HOME} and
     *        {@code LANG} of it
     * @param stdin the standard input, for the {@code stdin} sources
     * @param out receives each line; called from several threads, one line at a time
     * @param anomalyReports write a report line for each protocol anomaly
     * @return the running {@code serve}
     * @throws CliException with {@link ExitCode#INTERNAL} if a node or a server cannot start, with
     *         {@link ExitCode#USAGE} if the network settings do not agree
     * @throws HubAbsentException if no BACnet/SC hub answers, for a reason that is not a certificate
     */
    public static Serve start(ServeConfig config, Network network, NetworkSettings networkSettings,
            Map<String, String> environment, InputStream stdin, Consumer<String> out, boolean anomalyReports)
            throws HubAbsentException {
        Serve s = new Serve(Objects.requireNonNull(config, "config"), Objects.requireNonNull(out, "out"),
                anomalyReports);
        boolean started = false;
        try {
            s.open(network, networkSettings, environment, stdin);
            started = true;
        } catch (HubAbsentException e) {
            s.hubAbsent = true;
            throw e;
        } finally {
            if (!started) {
                s.close();
            }
        }
        return s;
    }

    private void open(Network network, NetworkSettings ns, Map<String, String> environment, InputStream stdin)
            throws HubAbsentException {
        ServeConfig c = config;
        secure = ns.secureConnect().isPresent();
        Sampler sampler = new Sampler(c.bounds(), environment, new HttpFetch(Limits.SERVE_HTTP_TIMEOUT));
        writes = new Writes(c, sampler, out, this::server, secure);
        closers.add(writes::close);
        feeds = new Feeds(sampler, out, this::server);
        BACnetNode first;
        if (c.gateway().isEmpty()) {
            Device d = c.devices().get(0);
            first = node(identity(build(network, ns), d.instance(), d.name(), d.vendorId()), d);
            device(first, d, c, b -> SecurePort.add(b, ns, OptionalInt.empty()));
        } else {
            ServeConfig.Gateway g = c.gateway().get();
            VirtualNetwork virtual = VirtualNetwork.builder(g.virtualNetwork()).build();
            closers.add(virtual::close);
            first = node(identity(build(network, ns).networkNumber(g.network()).routeTo(virtual), g.instance(),
                    g.name(), g.vendorId()), null);
            BACnetServer.Builder own = BACnetServer.builder().node(first).diagnosticListener(this::event);
            SecurePort.add(own, ns, OptionalInt.of(g.network()));
            BACnetServer gateway = own.build();
            closers.add(gateway::close);
            startServer(gateway, g.instance());
            servers.put(g.instance(), gateway);
            for (Device d : c.devices()) {
                device(node(identity(BACnetNode.builder().virtualNetwork(virtual), d.instance(), d.name(),
                        d.vendorId()), d), d, c, b -> { });
            }
        }
        report(c, ns, first.localAddress());
        for (Device d : c.devices()) {
            d.objects().forEach(p -> feeds.start(d, p));
        }
        feeds.readStdin(stdin, c);
        eventLines.release();
    }

    private Optional<BACnetServer> server(int device) {
        return Optional.ofNullable(servers.get(device));
    }

    private static BACnetNode.Builder build(Network network, NetworkSettings ns) {
        try {
            return network.builder(ns);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: " + Text.oneLine(e.getMessage()));
        }
    }

    private BACnetNode node(BACnetNode.Builder builder, Device d) {
        if (d != null) {
            d.description().ifPresent(builder::description);
            d.location().ifPresent(builder::location);
        }
        BACnetNode n;
        try {
            n = builder.build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: " + Text.oneLine(e.getMessage()));
        }
        closers.add(n::close);
        return n;
    }

    private BACnetNode.Builder identity(BACnetNode.Builder node, int instance, String name, int vendor) {
        return node.device(instance, name).vendor(vendor, VENDOR_NAME).modelName(MODEL_NAME)
                .diagnosticListener(this::event).anomalyReports(anomalyReports).callbackExecutor(events);
    }

    /** Builds and starts the server of one device, with its objects, its write rules, its store and its port. */
    private void device(BACnetNode node, Device d, ServeConfig c, Consumer<BACnetServer.Builder> port)
            throws HubAbsentException {
        ServerLimits limits = ServerLimits.builder().maxObjects(d.objects().size() + OWN_OBJECTS)
                .maxWriteHandlerTime(Writes.HANDLER_TIME).build();
        BACnetServer.Builder builder = BACnetServer.builder().node(node).diagnosticListener(this::event)
                .limits(limits).writePolicy(writes.policy(d.instance())).writeHandler(writes.handler(d.instance()));
        c.stateDir().ifPresent(dir -> builder.stateStore(new com.monindo.protocol.bacnet.cli.sim.FileStateStore(dir,
                d.instance())));
        port.accept(builder);
        BACnetServer server = builder.build();
        closers.add(server::close);
        for (LocalObject o : ServedObjects.build(d)) {
            try {
                server.addObject(o);
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new CliException(ExitCode.USAGE, "device " + d.instance() + ": "
                        + Text.oneLine(e.getMessage()));
            }
        }
        startServer(server, d.instance());
        servers.put(d.instance(), server);
    }

    private void event(DiagnosticEvent e) {
        eventLines.event(e);
        if (e.kind() == DiagnosticEvent.Kind.NETWORK_ERROR) {
            Matcher m = SC_ERROR.matcher(e.detail());
            if (m.find()) {
                long code = Long.parseLong(m.group(1));
                if (code >= ErrorCode.TLS_CLIENT_CERTIFICATE_ERROR.value()
                        && code <= ErrorCode.TLS_SERVER_CERTIFICATE_REVOKED.value()) {
                    certificateError = true;
                }
            }
            networkError.countDown();
        }
    }

    /** Whether the start failed because no hub answers. A certificate that is refused needs the operator. */
    private boolean noHub(BACnetTransportException e) {
        if (!secure || !String.valueOf(e.getMessage()).startsWith(NO_HUB)) {
            return false;
        }
        try {
            return !networkError.await(1, TimeUnit.SECONDS) || !certificateError;
        } catch (InterruptedException i) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void startServer(BACnetServer server, int instance) throws HubAbsentException {
        try {
            server.start();
        } catch (BACnetTransportException e) {
            if (noHub(e)) {
                throw new HubAbsentException(Text.oneLine(e.getMessage()));
            }
            throw new CliException(ExitCode.INTERNAL, "device " + instance + " cannot start: "
                    + Text.oneLine(e.getMessage()));
        } catch (UncheckedIOException e) {
            throw new CliException(ExitCode.INTERNAL, "device " + instance + " cannot start: "
                    + Text.oneLine(String.valueOf(e.getCause().getMessage())));
        }
    }

    private void report(ServeConfig c, NetworkSettings ns, Optional<InetSocketAddress> local) {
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
        out.accept(c.gateway().map(g -> "mode: gateway " + g.instance() + " on network " + g.network()
                + ", devices on virtual network " + g.virtualNetwork())
                .orElse("mode: device " + c.devices().get(0).instance()));
        for (Device d : c.devices()) {
            out.accept(describe(d));
        }
        out.accept(writeRules(c, secure));
        c.stateDir().ifPresent(dir -> out.accept("state: " + dir.toAbsolutePath()));
    }

    private static String describe(Device d) {
        long sources = d.objects().stream().filter(p -> p.source().isPresent()).count();
        long writable = d.objects().stream().filter(Point::writable).count();
        long programs = d.objects().stream().filter(p -> p.onWrite().isPresent()).count();
        long logs = d.objects().stream().filter(Point::trendLog).count();
        return "device " + d.instance() + ": " + d.objects().size() + " objects, " + sources + " sources, " + writable
                + " writable, " + programs + " on-write programs, " + logs + " trend logs";
    }

    private static String writeRules(ServeConfig c, boolean secure) {
        boolean any = c.devices().stream().flatMap(d -> d.objects().stream()).anyMatch(Point::writable);
        if (secure && any) {
            return c.allowSecureConnect() ? "writes: permitted from every node of the BACnet/SC hub, to the writable "
                    + "objects only" : "writes: refused: over BACnet/SC, a write needs writes.allow-secure-connect";
        }
        if (c.allowFrom().isEmpty() || !any) {
            return "writes: refused" + (any ? ": writes.allow-from is empty" : ": no object is writable");
        }
        return "writes: permitted from " + c.allowFrom().stream().map(InetAddress::getHostAddress)
                .collect(Collectors.joining(", ")) + ", to the writable objects only";
    }

    /** The result of a reload. */
    public enum Reload {
        /** The new configuration is in use. */
        DONE,
        /** Nothing changed. */
        UNCHANGED,
        /** The change needs a restart; the old configuration stays in use. */
        RESTART_NEEDED,
        /** A change failed part of the way; some objects may be missing. */
        FAILED
    }

    /**
     * Applies a new configuration of the same devices and network: the objects that changed are made again, the
     * others keep their values; the write rules change at once. A change of the gateway, of a device, of the network,
     * of {@code state-dir} or of {@code limits} needs a restart: the old configuration then stays in use. One reload
     * runs at a time.
     *
     * @param next the new configuration, read and checked
     * @return the result; a line tells it too
     */
    public Reload reload(ServeConfig next) {
        synchronized (reloading) {
            if (closed.get()) {
                return Reload.RESTART_NEEDED;
            }
            ServeConfig now = config;
            Optional<String> why = restart(now, next);
            if (why.isPresent()) {
                reloadFailures.increment();
                out.accept("reload: refused: " + why.get() + " changed; restart serve to use it");
                return Reload.RESTART_NEEDED;
            }
            List<Change> changes = new ArrayList<>();
            try {
                for (Device d : next.devices()) {
                    changes.add(change(now.device(d.instance()).orElseThrow(), d));
                }
            } catch (CliException e) {
                reloadFailures.increment();
                out.accept("reload: refused: " + Text.oneLine(e.getMessage()));
                return Reload.RESTART_NEEDED;
            }
            int removed = 0;
            int added = 0;
            try {
                for (Change c : changes) {
                    BACnetServer server = servers.get(c.device().instance());
                    for (Point p : c.gone()) {
                        feeds.stop(c.device().instance(), p.id());
                        server.removeObject(p.id());
                        removed++;
                    }
                    for (LocalObject o : c.built()) {
                        server.addObject(o);
                        added++;
                    }
                }
            } catch (IllegalArgumentException | IllegalStateException e) {
                reloadFailures.increment();
                out.accept("reload: failed: " + Text.oneLine(e.getMessage()) + "; restart serve");
                return Reload.FAILED;
            } finally {
                config = next;
                writes.config(next);
                for (Change c : changes) {
                    c.fresh().forEach(p -> feeds.start(c.device(), p));
                }
            }
            boolean rules = !now.allowFrom().equals(next.allowFrom())
                    || now.allowSecureConnect() != next.allowSecureConnect();
            if (removed == 0 && added == 0 && !rules) {
                out.accept("reload: no change");
                return Reload.UNCHANGED;
            }
            reloads.increment();
            out.accept("reload: done: " + removed + " objects removed or changed, " + added + " objects added or "
                    + "changed" + (rules ? "; " + writeRules(next, secure) : ""));
            return Reload.DONE;
        }
    }

    /** The objects of one device that a reload removes, and those it adds, already built. */
    private record Change(Device device, List<Point> gone, List<Point> fresh, List<LocalObject> built) {
    }

    private static Change change(Device old, Device d) {
        List<Point> gone = new ArrayList<>();
        for (Point p : old.objects()) {
            Optional<Point> q = d.object(p.id());
            if (q.isEmpty() || !same(p, q.get())) {
                gone.add(p);
            }
        }
        List<Point> fresh = new ArrayList<>();
        List<LocalObject> built = new ArrayList<>();
        for (Point p : d.objects()) {
            Optional<Point> q = old.object(p.id());
            if (q.isEmpty() || !same(p, q.get())) {
                fresh.add(p);
                built.add(ServedObjects.build(p));
            }
        }
        return new Change(d, gone, fresh, built);
    }

    /** What changed that a reload cannot apply, or empty. */
    private static Optional<String> restart(ServeConfig now, ServeConfig next) {
        if (!now.gateway().equals(next.gateway())) {
            return Optional.of("the gateway");
        }
        if (now.devices().size() != next.devices().size()) {
            return Optional.of("the list of devices");
        }
        for (int i = 0; i < now.devices().size(); i++) {
            Device a = now.devices().get(i);
            Device b = next.devices().get(i);
            if (a.instance() != b.instance() || !a.name().equals(b.name()) || a.vendorId() != b.vendorId()
                    || !a.description().equals(b.description()) || !a.location().equals(b.location())) {
                return Optional.of("device " + a.instance());
            }
        }
        if (!now.network().equals(next.network()) || !now.foreignDevice().equals(next.foreignDevice())
                || !now.secureConnect().equals(next.secureConnect())) {
            return Optional.of("the network");
        }
        if (!now.stateDir().equals(next.stateDir())) {
            return Optional.of("state-dir");
        }
        if (!now.bounds().equals(next.bounds())) {
            return Optional.of("limits");
        }
        return Optional.empty();
    }

    /** Whether two objects are the same but for their place in the file. */
    static boolean same(Point a, Point b) {
        return a.equals(new Point(b.id(), b.name(), b.description(), b.units(), b.covIncrement(), b.min(), b.max(),
                b.states(), b.activeText(), b.inactiveText(), b.value(), b.writable(), b.priorities(), b.source(),
                b.onWrite(), b.log(), a.where()));
    }

    /** The configuration in use. */
    public ServeConfig config() {
        return config;
    }

    /**
     * The counters in the Prometheus text format: the statistics of each server, labelled with its device instance,
     * then the counters of the sources, the writes, standard input and the reloads. Label values are device
     * instances only: no text of the file or of a peer.
     *
     * @return the text
     */
    public String metrics() {
        StringBuilder b = new StringBuilder();
        metric(b, "bacnet_serve_up", "gauge", "1 while serve runs.", Map.of("", 1L));
        Map<Integer, BACnetServer> all = new java.util.TreeMap<>(servers);
        for (RecordComponent rc : ServerStatistics.class.getRecordComponents()) {
            Map<String, Long> values = new LinkedHashMap<>();
            for (Map.Entry<Integer, BACnetServer> e : all.entrySet()) {
                values.put("device=\"" + e.getKey() + "\"", statistic(rc, e.getValue().statistics()));
            }
            boolean gauge = rc.getName().equals("activeSubscriptions") || rc.getName().equals("objects");
            metric(b, "bacnet_server_" + snake(rc.getName()) + (gauge ? "" : "_total"), gauge ? "gauge" : "counter",
                    "The " + snake(rc.getName()).replace('_', ' ') + " of the server of each device.", values);
        }
        Map<Integer, Feeds.Counts> counts = new java.util.TreeMap<>(feeds.counts());
        Map<String, Long> runs = new LinkedHashMap<>();
        Map<String, Long> failures = new LinkedHashMap<>();
        Map<String, Long> fault = new LinkedHashMap<>();
        for (Device d : config.devices()) {
            Feeds.Counts c = counts.get(d.instance());
            String label = "device=\"" + d.instance() + "\"";
            runs.put(label, c == null ? 0 : c.runs().sum());
            failures.put(label, c == null ? 0 : c.failures().sum());
            fault.put(label, feeds.inFault(d.instance()));
        }
        metric(b, "bacnet_serve_source_runs_total", "counter", "The values that the sources gave.", runs);
        metric(b, "bacnet_serve_source_failures_total", "counter", "The runs of a source that gave a fault.",
                failures);
        metric(b, "bacnet_serve_objects_in_fault", "gauge", "The objects whose source gives a fault now.", fault);
        metric(b, "bacnet_serve_source_skipped_total", "counter",
                "The periods skipped because the run before was still busy.", Map.of("", feeds.skipped()));
        metric(b, "bacnet_serve_on_write_runs_total", "counter", "The on-write programs started.",
                Map.of("", writes.started()));
        metric(b, "bacnet_serve_on_write_failures_total", "counter", "The on-write programs that failed.",
                Map.of("", writes.failed()));
        metric(b, "bacnet_serve_on_write_busy_total", "counter",
                "The writes refused because every program slot was busy.", Map.of("", writes.busy()));
        List<Long> stdin = feeds.stdin();
        metric(b, "bacnet_serve_stdin_lines_total", "counter", "The lines read on standard input.",
                Map.of("", stdin.get(0)));
        metric(b, "bacnet_serve_stdin_dropped_total", "counter", "The lines dropped over the rate limit.",
                Map.of("", stdin.get(1)));
        metric(b, "bacnet_serve_stdin_refused_total", "counter", "The lines refused.", Map.of("", stdin.get(2)));
        metric(b, "bacnet_serve_reloads_total", "counter", "The reloads that changed something.",
                Map.of("", reloads.sum()));
        metric(b, "bacnet_serve_reload_failures_total", "counter", "The reloads refused or failed.",
                Map.of("", reloadFailures.sum()));
        return b.toString();
    }

    private static long statistic(RecordComponent rc, ServerStatistics s) {
        try {
            Object v = rc.getAccessor().invoke(s);
            return v instanceof Number n ? n.longValue() : 0;
        } catch (IllegalAccessException | InvocationTargetException e) {
            return 0;
        }
    }

    private static void metric(StringBuilder b, String name, String type, String help, Map<String, Long> values) {
        b.append("# HELP ").append(name).append(' ').append(help).append('\n');
        b.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        for (Map.Entry<String, Long> e : values.entrySet()) {
            b.append(name);
            if (!e.getKey().isEmpty()) {
                b.append('{').append(e.getKey()).append('}');
            }
            b.append(' ').append(e.getValue()).append('\n');
        }
    }

    /** {@code requestsServed} gives {@code requests_served}. */
    static String snake(String camel) {
        StringBuilder b = new StringBuilder();
        for (char c : camel.toCharArray()) {
            if (c >= 'A' && c <= 'Z') {
                b.append('_').append((char) (c - 'A' + 'a'));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** The identifiers of the objects of a device that the server holds now, for the tests. */
    List<ObjectIdentifier> objects(int device) {
        return server(device).map(BACnetServer::objects).orElse(List.of());
    }

    /** The server of a device, for the tests. */
    Optional<BACnetServer> serverOf(int device) {
        return server(device);
    }

    /**
     * Stops the sources and the programs, closes the servers and the nodes in the reverse order of their start,
     * writes their last events, then writes {@code stopped}. Idempotent.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        synchronized (reloading) {
            if (feeds != null) {
                feeds.close();
            }
            for (int i = closers.size() - 1; i >= 0; i--) {
                closers.get(i).run();
            }
        }
        events.shutdown();
        Threads.await(events);
        if (hubAbsent) {
            return; // the caller tells why, and starts again
        }
        eventLines.release();
        out.accept("stopped");
    }
}
