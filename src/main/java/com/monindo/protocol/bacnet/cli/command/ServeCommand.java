package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.IpNetwork;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.http.MetricsEndpoint;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.serve.ConfigWatch;
import com.monindo.protocol.bacnet.cli.serve.HubAbsentException;
import com.monindo.protocol.bacnet.cli.serve.EventSpec;
import com.monindo.protocol.bacnet.cli.serve.Serve;
import com.monindo.protocol.bacnet.cli.serve.ServeCheck;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig;
import com.monindo.protocol.bacnet.cli.serve.ServeConfigReader;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet serve}: values of programs, files, HTTP and standard input as BACnet objects. */
@Command(name = "serve", description = "Publish values as BACnet objects, as a configuration file sets them: from a "
        + "program, a file, an HTTP address, standard input or a generator. A source that fails keeps the last value "
        + "and sets Reliability. A write needs both writes.allow-from and writable: true; its on-write program runs "
        + "before the answer. BACnet/IP has no authentication. It runs until Ctrl+C, or for --duration. --check "
        + "runs each source once and opens no socket.")
public final class ServeCommand extends BaseCommand {

    /** The schema of the JSON output of {@code --check}. */
    public static final String SCHEMA = "bacnet-cli/serve-check/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final List<OutputFormat> RUN_OUTPUTS = List.of(OutputFormat.TABLE);
    private static final Pattern WITH_PORT = Pattern.compile(".*:[0-9]{1,5}");

    @Parameters(index = "0", paramLabel = "FILE", description = "The configuration file (YAML).")
    private Path file;

    @Option(names = "--check", description = "Check the file, run each source once and show what it gives, then "
            + "stop. No socket opens and no on-write program runs. Exit code 6 when a source gives a fault.")
    private boolean check;

    @Option(names = "--watch-config", description = "Reload the file when it changes. A change of the devices, the "
            + "network, state-dir or limits needs a restart. SIGHUP also reloads it, where the system has it.")
    private boolean watch;

    @Option(names = "--metrics", paramLabel = "ADDRESS:PORT", description = "Serve the counters as Prometheus text "
            + "at http://ADDRESS:PORT/metrics. It has no authentication: use a loopback or a management address. "
            + "Default: no metrics.")
    private String metrics;

    @Option(names = "--metrics-allow-from", paramLabel = "ADDRESS", description = "A client address or network, such "
            + "as 192.0.2.0/24, that may read the metrics; repeat it, at most 32 times. Needed when --metrics is not "
            + "a loopback address. This computer may always read them.")
    private List<String> metricsAllowFrom = new ArrayList<>();

    @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "Stop after this time, 1s to 30d. Default: run until Ctrl+C.")
    private Duration duration;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ServeCommand(Context context) {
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
        Path path = context.host().directory().resolve(file);
        if (check) {
            OutputFormat format = context.format("serve --check", OUTPUTS);
            if (watch || metrics != null || duration != null) {
                throw new CliException(ExitCode.USAGE, "--check does not go with --watch-config, --metrics or "
                        + "--duration");
            }
            ServeConfig config = ServeConfigReader.read(path);
            return check(config, network(config).secureConnect().isPresent(), format);
        }
        context.format("serve", RUN_OUTPUTS);
        if (duration != null && !Durations.within(duration, Limits.MIN_SIM_DURATION, Limits.MAX_SIM_DURATION)) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
        }
        InetSocketAddress metricsAddress = metrics == null ? null : metricsAddress(metrics);
        List<IpNetwork> readers = IpNetwork.option(metricsAllowFrom, "--metrics-allow-from");
        if (metricsAddress == null && !readers.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--metrics-allow-from goes with --metrics");
        }
        if (metricsAddress != null && readers.isEmpty() && !metricsAddress.getAddress().isLoopbackAddress()) {
            throw new CliException(ExitCode.USAGE, "--metrics: an address that is not loopback needs "
                    + "--metrics-allow-from, because the metrics have no authentication");
        }
        ServeConfig config = ServeConfigReader.read(path);
        NetworkSettings ns = network(config);
        return run(path, config, ns, metricsAddress, readers);
    }

    private NetworkSettings network(ServeConfig config) {
        Path base = config.file().getParent() == null ? config.file() : config.file().getParent();
        return context.session().network(config.network(), config.foreignDevice(), config.secureConnect(), base);
    }

    private static InetSocketAddress metricsAddress(String text) {
        if (!WITH_PORT.matcher(text.strip()).matches()) {
            throw new CliException(ExitCode.USAGE, "--metrics: give ADDRESS:PORT, such as 127.0.0.1:9180");
        }
        return Addresses.socket(text, 0, "--metrics");
    }

    private static String writers(ServeConfig config, boolean secure) {
        if (secure) {
            return config.allowSecureConnect() ? "permitted from every node of the BACnet/SC hub" : "refused";
        }
        return config.allowFrom().isEmpty() ? "refused" : "permitted from " + config.allowFrom().size() + " addresses";
    }

    /**
     * Starts {@code serve}. When no BACnet/SC hub answers, it tries again with a longer wait each time, until the end
     * of {@code --duration}.
     *
     * @return the running {@code serve}, or empty when the process stops during a wait
     */
    private Optional<Serve> start(ServeConfig config, NetworkSettings ns, long begin) throws InterruptedException {
        CountDownLatch stop = new CountDownLatch(1);
        Runnable unhook = context.host().onShutdown("bacnet-serve-wait", stop::countDown);
        try {
            Duration wait = Limits.SERVE_HUB_RETRY;
            while (true) {
                try {
                    return Optional.of(Serve.start(config, context.host().network(), ns, context.host().environment(),
                            context.host().stdin(), context::println, context.options().anomalyReports()));
                } catch (HubAbsentException e) {
                    if (duration != null && remaining(begin) <= wait.toNanos()) {
                        throw new CliException(ExitCode.INTERNAL, e.getMessage());
                    }
                    context.println("hub: " + e.getMessage() + "; next try in " + Durations.format(wait));
                    if (stop.await(wait.toNanos(), TimeUnit.NANOSECONDS)) {
                        context.println("stopped");
                        return Optional.empty();
                    }
                    Duration next = wait.multipliedBy(2);
                    wait = next.compareTo(Limits.MAX_SERVE_HUB_RETRY) > 0 ? Limits.MAX_SERVE_HUB_RETRY : next;
                }
            }
        } finally {
            unhook.run();
        }
    }

    /** The nanoseconds that {@code --duration} leaves. */
    private long remaining(long begin) {
        return duration.toNanos() - (System.nanoTime() - begin);
    }

    private int run(Path path, ServeConfig config, NetworkSettings ns, InetSocketAddress metricsAddress,
            List<IpNetwork> readers) throws InterruptedException {
        long begin = System.nanoTime();
        Optional<Serve> first = start(config, ns, begin);
        if (first.isEmpty()) {
            return ExitCode.SUCCESS.code();
        }
        Serve serve = first.get();
        MetricsEndpoint endpoint = null;
        ConfigWatch watcher = null;
        LinkedBlockingQueue<String> reloads = new LinkedBlockingQueue<>(1);
        Thread reloader = null;
        CountDownLatch stop = new CountDownLatch(1);
        Runnable unhook = context.host().onShutdown("bacnet-serve-stop", () -> {
            serve.close();
            stop.countDown();
        });
        try {
            if (metricsAddress != null) {
                try {
                    endpoint = MetricsEndpoint.start(metricsAddress, readers, serve::metrics);
                } catch (IOException e) {
                    throw new CliException(ExitCode.USAGE, "--metrics: " + metricsAddress + " cannot be bound: "
                            + Text.oneLine(String.valueOf(e.getMessage())));
                }
                InetSocketAddress a = endpoint.address();
                String host = a.getAddress().getHostAddress();
                context.println("metrics: http://" + (host.contains(":") ? "[" + host + "]" : host) + ":"
                        + a.getPort() + "/metrics");
            }
            reloader = Thread.ofPlatform().daemon().name("bacnet-serve-reload").start(() -> reloads(path, serve,
                    reloads));
            boolean hup = context.host().onHangUp(() -> request(reloads, "SIGHUP"));
            if (watch) {
                watcher = ConfigWatch.start(path, () -> request(reloads, "the file changed"));
            }
            context.println("reload: " + (watch ? "when the file changes" + (hup ? ", or on SIGHUP" : "")
                    : hup ? "on SIGHUP" : "off"));
            context.println("running: stop with Ctrl+C");
            if (duration == null) {
                stop.await();
            } else if (!stop.await(remaining(begin), TimeUnit.NANOSECONDS)) {
                context.trace("the duration of " + Durations.format(duration) + " is over");
            }
        } finally {
            if (watcher != null) {
                watcher.close();
            }
            if (reloader != null) {
                reloader.interrupt();
            }
            if (endpoint != null) {
                endpoint.close();
            }
            unhook.run();
            serve.close();
        }
        return ExitCode.SUCCESS.code();
    }

    /**
     * Asks for a reload. One reload waits at most: it reads the file when it starts, so a later request adds nothing.
     */
    private void request(LinkedBlockingQueue<String> reloads, String why) {
        if (!reloads.offer(why)) {
            context.println("reload: " + why + ": a reload already waits");
        }
    }

    /** Reads the file again at each request and applies it; a file that breaks a rule changes nothing. */
    private void reloads(Path path, Serve serve, LinkedBlockingQueue<String> requests) {
        try {
            while (true) {
                String why = requests.take();
                context.println("reload: " + why);
                try {
                    ServeConfig next;
                    try {
                        next = ServeConfigReader.read(path);
                        network(next);
                    } catch (CliException e) {
                        context.println("reload: refused: " + Text.oneLine(e.getMessage()));
                        continue;
                    }
                    serve.reload(next);
                } catch (RuntimeException e) {
                    // A defect must not end this thread: the later requests would then be ignored.
                    context.println("reload: failed: " + e.getClass().getSimpleName() + "; restart serve");
                }
            }
        } catch (InterruptedException e) {
            // stopped
        }
    }

    /** A value for the table: the state text of a multi-state object, the text of a binary state. */
    private static String display(ServeConfig.Point p, BACnetValue v) {
        if (p.multiState() && v instanceof BACnetValue.Unsigned u && u.value() >= 1 && u.value() <= p.states().size()) {
            return p.states().get((int) u.value() - 1);
        }
        if (p.binary() && v instanceof BACnetValue.Enumerated e) {
            return e.value() == 1 ? p.activeText().orElse("active") : p.inactiveText().orElse("inactive");
        }
        return Values.plain(v);
    }

    private static Map<String, Object> access(List<InetAddress> from, boolean secureConnect) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowFrom", from.stream().map(InetAddress::getHostAddress).toList());
        m.put("allowSecureConnect", secureConnect);
        return m;
    }

    private int check(ServeConfig config, boolean secure, OutputFormat format) throws InterruptedException {
        Serve.password(config, context.host().environment()).ifPresent(p -> Arrays.fill(p, '\0'));
        List<ServeCheck.Row> rows = ServeCheck.run(config, context.host().environment());
        boolean faults = rows.stream().anyMatch(ServeCheck.Row::fault);
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("file", config.file().toString());
            doc.put("result", faults ? "faults" : "ok");
            doc.put("gateway", config.gateway().map(g -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", g.instance());
                m.put("name", g.name());
                m.put("network", g.network());
                m.put("virtualNetwork", g.virtualNetwork());
                return (Object) m;
            }).orElse(null));
            List<Object> devices = new ArrayList<>();
            for (ServeConfig.Device d : config.devices()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", d.instance());
                m.put("name", d.name());
                m.put("objects", d.objects().size());
                m.put("sources", d.objects().stream().filter(p -> p.source().isPresent()).count());
                m.put("writable", d.objects().stream().filter(ServeConfig.Point::writable).count());
                m.put("onWrite", d.objects().stream().filter(p -> p.onWrite().isPresent()).count());
                m.put("trendLogs", d.objects().stream().filter(ServeConfig.Point::trendLog).count());
                long alarms = d.objects().stream().filter(p -> p.event().orElse(null) instanceof EventSpec.Alarm)
                        .count();
                m.put("alarms", alarms);
                m.put("files", d.objects().stream().filter(ServeConfig.Point::file).count());
                m.put("eventObjects", d.objects().stream().filter(p -> p.event().isPresent()).count() - alarms);
                m.put("timeRecipients", d.timeMaster().map(t -> t.recipients().size() + t.utcRecipients().size())
                        .orElse(0));
                devices.add(m);
            }
            doc.put("devices", devices);
            doc.put("allowWriteFrom", config.allowFrom().stream().map(InetAddress::getHostAddress).toList());
            doc.put("allowWriteSecureConnect", config.allowSecureConnect());
            ServeConfig.AlarmAccess access = config.alarms();
            Map<String, Object> alarmAccess = new LinkedHashMap<>();
            alarmAccess.put("acknowledgeFrom", access.acknowledgeFrom().stream().map(InetAddress::getHostAddress)
                    .toList());
            alarmAccess.put("acknowledgeSecureConnect", access.acknowledgeSecureConnect());
            alarmAccess.put("recipientsFrom", access.recipientsFrom().stream().map(InetAddress::getHostAddress)
                    .toList());
            alarmAccess.put("recipientsSecureConnect", access.recipientsSecureConnect());
            doc.put("alarmAccess", alarmAccess);
            Map<String, Object> management = access(config.management().from(), config.management().secureConnect());
            management.put("maxObjects", config.management().maxObjects());
            doc.put("objectManagement", management);
            Map<String, Object> control = access(config.control().from(), config.control().secureConnect());
            control.put("password", config.control().password().isPresent());
            doc.put("deviceControl", control);
            List<Object> sources = new ArrayList<>();
            for (ServeCheck.Row r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", r.device());
                m.put("object", Values.object(r.point().id()));
                m.put("source", r.kind());
                m.put("value", r.value().map(Values::json).orElse(null));
                m.put("reliability", r.reliability().orElse(null));
                m.put("reason", r.why().isEmpty() ? null : r.why());
                sources.add(m);
            }
            doc.put("sources", sources);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("DEVICE", "OBJECT", "SOURCE", "VALUE", "RELIABILITY", "CAUSE");
            for (ServeCheck.Row r : rows) {
                t.row(r.device(), Values.object(r.point().id()), r.kind(),
                        r.value().map(v -> display(r.point(), v)).orElse(r.reliability().isEmpty() ? "not run" : "-"),
                        r.reliability().orElse("-"), Text.oneLine(r.why()));
            }
            context.print(t.render());
            long objects = config.devices().stream().mapToLong(d -> d.objects().size()).sum();
            context.note(config.devices().size() + " devices, " + objects + " objects, " + rows.size()
                    + " sources, " + rows.stream().filter(ServeCheck.Row::fault).count() + " faults; writes "
                    + writers(config, secure));
        }
        return faults ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }
}
