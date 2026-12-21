package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.node.ForeignDeviceStatus;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet doctor}: checks the settings and the network, one line for each check, with its fix. */
@Command(name = "doctor", description = "Check the settings, the socket, the discovery of devices, the foreign-device "
        + "registration and the BACnet/SC certificates. One line for each check, with its fix. Exit code 6 when a "
        + "check fails.")
public final class DoctorCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/doctor/1";

    /** A certificate that ends sooner than this gives a warning. */
    static final Duration CERTIFICATE_WARNING = Duration.ofDays(30);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long the discovery check waits for answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    /** The result of one check. */
    enum Status {
        /** The check passed. */
        OK,
        /** The check passed, with a risk. */
        WARN,
        /** The check failed. */
        FAIL,
        /** The check did not run, or cannot be done. */
        SKIP
    }

    private record Check(String name, Status status, String detail, String fix) {
    }

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public DoctorCommand(Context context) {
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
        OutputFormat format = context.format("doctor", OUTPUTS);
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        List<Check> checks = new ArrayList<>();
        Session session = context.session();
        NetworkSettings settings = null;
        try {
            String site = session.profile().map(p -> "site profile '" + p.name() + "'").orElse("no site profile");
            settings = session.network();
            checks.add(new Check("settings", Status.OK, site + "; " + describe(settings), ""));
        } catch (CliException e) {
            checks.add(new Check("settings", Status.FAIL, Text.oneLine(e.getMessage()), "correct the setting"));
        }
        if (settings != null) {
            checkCertificates(settings, checks);
            boolean connected = false;
            try {
                session.client();
                connected = true;
                checks.add(new Check("socket", Status.OK, settings.secureConnect().isPresent() ? "connected to the hub"
                        : "open on " + session.node().localAddress().map(Object::toString).orElse("the link"), ""));
            } catch (CliException e) {
                String first = e.getMessage().lines().findFirst().orElse("");
                String fix;
                if (settings.secureConnect().isPresent()) {
                    fix = "check the hub URI, the certificates and the network path to the hub";
                } else if (settings.bind().isEmpty()) {
                    fix = "give --bind <address> and --broadcast <address>, or --site <profile>. The interfaces of "
                            + "this computer: " + String.join("; ", Network.interfaces().lines().map(String::strip)
                                    .filter(l -> !l.isEmpty()).toList());
                } else {
                    fix = "another program may use the port: give --port, or stop that program";
                }
                checks.add(new Check("socket", Status.FAIL, Text.oneLine(first), fix));
            }
            checks.add(new Check("own broadcast", Status.SKIP, "not checked: the library does not report the "
                    + "broadcasts that the node receives from itself", ""));
            if (connected) {
                checkDiscovery(session, settings, window, checks);
            }
        }
        checkStateDir(session, checks);
        write(format, checks);
        return checks.stream().anyMatch(c -> c.status() == Status.FAIL) ? ExitCode.PARTIAL.code()
                : ExitCode.SUCCESS.code();
    }

    /** The group of the library when the profile gives none: the one of the local link. */
    private static final String DEFAULT_GROUP = "ff02::bac0";

    private static boolean ipv6(NetworkSettings s) {
        return s.secureConnect().isEmpty() && s.bind().filter(Inet6Address.class::isInstance).isPresent();
    }

    private static String describe(NetworkSettings s) {
        if (s.secureConnect().isPresent()) {
            return "BACnet/SC, hub " + s.secureConnect().get().primaryHub();
        }
        if (ipv6(s)) {
            return "BACnet/IPv6 on " + s.bind().get().getHostAddress() + " port " + s.port() + ", multicast group "
                    + s.multicast().map(InetAddress::getHostAddress).orElse(DEFAULT_GROUP + " (the default)")
                    + s.foreignDevice().map(f -> ", foreign device of " + f.bbmd()).orElse("")
                    + ", timeout " + Durations.format(s.timeout()) + ", " + s.retries() + " retries";
        }
        return "BACnet/IP on " + s.bind().map(a -> a.getHostAddress()).orElse("no address") + " port " + s.port()
                + s.broadcast().map(b -> ", broadcast " + b.getHostAddress()).orElse("")
                + (s.broadcastPort().isPresent() ? ", broadcast port " + s.broadcastPort().getAsInt() : "")
                + s.foreignDevice().map(f -> ", foreign device of " + f.bbmd()).orElse("")
                + ", timeout " + Durations.format(s.timeout()) + ", " + s.retries() + " retries";
    }

    private void checkDiscovery(Session session, NetworkSettings settings, Duration window, List<Check> checks)
            throws InterruptedException {
        try {
            List<DiscoveredDevice> found = session.await(session.client().discover(window), window);
            if (found.isEmpty()) {
                checks.add(new Check("discovery", Status.FAIL, "no device answered a Who-Is in "
                        + Durations.format(window), settings.foreignDevice().isPresent()
                        ? "check that the BBMD forwards broadcasts to the devices"
                        : ipv6(settings) ? "check network.multicast in the site profile: every node of the network "
                                + "uses the same group (" + DEFAULT_GROUP + " when it is not set, ff05::bac0 is "
                                + "also common); for another network, give --bbmd"
                        : "check --broadcast (the broadcast address of the interface); for another subnet, give "
                                + "--bbmd"));
            } else {
                checks.add(new Check("discovery", Status.OK, found.size() + " device" + (found.size() == 1 ? "" : "s")
                        + " answered a Who-Is", ""));
            }
        } catch (BACnetException e) {
            checks.add(new Check("discovery", Status.FAIL, Text.oneLine(e.getMessage()), "run again with --verbose"));
        }
        if (settings.foreignDevice().isPresent()) {
            Optional<ForeignDeviceStatus> fd = session.node().foreignDeviceStatus();
            ForeignDeviceStatus.State state = fd.map(ForeignDeviceStatus::state)
                    .orElse(ForeignDeviceStatus.State.PENDING);
            switch (state) {
                case REGISTERED -> checks.add(new Check("foreign device", Status.OK, "registered with "
                        + settings.foreignDevice().get().bbmd(), ""));
                case REFUSED -> checks.add(new Check("foreign device", Status.FAIL, "the BBMD refused the "
                        + "registration" + fd.flatMap(f -> f.resultCode().isPresent()
                        ? Optional.of(" (result code " + f.resultCode().getAsInt() + ")") : Optional.empty())
                        .orElse(""), "allow foreign devices on the BBMD, or use another BBMD"));
                default -> checks.add(new Check("foreign device", Status.FAIL, "no answer from the BBMD "
                        + settings.foreignDevice().get().bbmd(), "check the address and the port of the BBMD, and "
                        + "that UDP is open to it"));
            }
        }
    }

    private static void checkCertificates(NetworkSettings settings, List<Check> checks) {
        if (settings.secureConnect().isEmpty()) {
            return;
        }
        SecureConnect sc = settings.secureConnect().get();
        List<Path> files = new ArrayList<>();
        files.add(sc.certificate());
        files.addAll(sc.caCertificates());
        Instant now = Instant.now();
        for (Path f : files) {
            String name = "certificate " + f.getFileName();
            try (InputStream in = Files.newInputStream(f)) {
                X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(in);
                Instant end = c.getNotAfter().toInstant();
                Instant start = c.getNotBefore().toInstant();
                if (now.isBefore(start)) {
                    checks.add(new Check(name, Status.FAIL, "valid only from " + start, "check the clock of this "
                            + "computer"));
                } else if (now.isAfter(end)) {
                    checks.add(new Check(name, Status.FAIL, "expired on " + end, "get a new certificate"));
                } else if (now.plus(CERTIFICATE_WARNING).isAfter(end)) {
                    checks.add(new Check(name, Status.WARN, "expires on " + end, "get a new certificate soon"));
                } else {
                    checks.add(new Check(name, Status.OK, "valid until " + end, ""));
                }
            } catch (IOException | CertificateException | ClassCastException e) {
                checks.add(new Check(name, Status.FAIL, "cannot be read as a PEM X.509 certificate", "check the "
                        + "path in the secure-connect section"));
            }
        }
        if (!Files.isReadable(sc.privateKey())) {
            checks.add(new Check("private key", Status.FAIL, "the key file cannot be read", "check the path and the "
                    + "permissions of the key file"));
        }
    }

    private static void checkStateDir(Session session, List<Check> checks) {
        Path dir = session.dirs().state();
        Path existing = dir;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing != null && Files.isDirectory(existing) && Files.isWritable(existing)) {
            checks.add(new Check("audit trail", Status.OK, "can be written in " + dir, ""));
        } else {
            checks.add(new Check("audit trail", Status.FAIL, dir + " cannot be written: commands that change a "
                    + "device will refuse to send", "give a writable directory in BACNET_STATE_DIR"));
        }
    }

    private void write(OutputFormat format, List<Check> checks) {
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (Check c : checks) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("check", c.name());
                m.put("status", c.status().name().toLowerCase(Locale.ROOT));
                m.put("detail", c.detail());
                m.put("fix", c.fix().isEmpty() ? null : c.fix());
                list.add(m);
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("checks", list);
            context.println(Json.write(doc, true));
            return;
        }
        Table t = new Table("STATUS", "CHECK", "DETAIL");
        for (Check c : checks) {
            t.row(c.status().name().toLowerCase(Locale.ROOT), c.name(), c.detail()
                    + (c.fix().isEmpty() ? "" : ". Fix: " + c.fix()));
        }
        context.print(t.render());
    }
}
