package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.sc.TestCertificates;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.ScHub;
import com.monindo.protocol.bacnet.server.ScNetworkPort;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet sc}: the BACnet/SC tools for a test network. */
@Command(name = "sc", description = "BACnet/SC tools for a test network: a hub, and test certificates.")
public final class ScCommand extends BaseCommand {

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ScCommand(Context context) {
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
        throw new CliException(ExitCode.USAGE, "bacnet sc needs a command: hub or cert");
    }

    /**
     * {@code bacnet sc hub}: a BACnet/SC hub on this computer until Ctrl+C. The hub is the hub function of a BACnet
     * device whose own node connects to it.
     */
    @Command(name = "hub", description = "Run a BACnet/SC hub on this computer, for a test network, until Ctrl+C. "
            + "Nodes connect to it with TLS 1.3 and a certificate that a --ca certificate signed. The hub is also a "
            + "BACnet device: read the sc-hub-function-connection-status of its Network Port to see the nodes. Use it on "
            + "a test network only.")
    public static final class Hub extends BaseCommand {

        /** The schema of the JSON lines. */
        public static final String SCHEMA = "bacnet-cli/sc-hub/1";
        /** The default device instance of the hub. */
        public static final int DEVICE = 4_194_302;
        /** The vendor name of the device of the hub. */
        static final String VENDOR_NAME = "bacnet-cli";
        /** The model name of the device of the hub. */
        static final String MODEL_NAME = "bacnet sc hub";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSONL);

        @Option(names = "--listen", required = true, paramLabel = "ADDRESS:PORT",
                description = "The address and TCP port where the hub listens, such as 192.0.2.10:4443, or "
                        + "127.0.0.1:0 for a free port. 0.0.0.0 listens on every interface.")
        private String listen;

        @Parameters(index = "0", paramLabel = "CERTIFICATE", description = "The certificate file of the hub (PEM).")
        private Path certificate;

        @Parameters(index = "1", paramLabel = "KEY-FILE", description = "The file of the private key of the hub (PEM, "
                + "PKCS#8 or SEC 1). Keep it readable by you only.")
        private Path key;

        @Option(names = "--ca", required = true, paramLabel = "FILE",
                description = "A CA certificate (PEM) that signs the certificates of the nodes. Repeat it for more "
                        + "CAs, at most 8.")
        private List<Path> ca = new ArrayList<>();

        @Option(names = "--device", paramLabel = "INSTANCE",
                description = "The device instance of the hub, 0 to 4194302. Default: 4194302.")
        private int device = DEVICE;

        @Option(names = "--name", paramLabel = "TEXT", description = "The device name of the hub. Default: BACnet/SC "
                + "hub.")
        private String name = "BACnet/SC hub";

        @Option(names = "--max-connections", paramLabel = "N",
                description = "The most nodes connected at the same time, 1 to 1000. Default: 100.")
        private int maxConnections = 100;

        @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
                description = "Stop after this time, 1s to 30d. Default: run until Ctrl+C.")
        private Duration duration;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Hub(Context context) {
            super(context);
        }

        /** Set when the hub stops: its own node then loses the hub, which is not a failure. */
        private volatile boolean stopping;

        /** An event of the libraries: as the other commands write it, but only as a trace once the hub stops. */
        private void libraryEvent(DiagnosticEvent e) {
            if (stopping) {
                context.trace("event " + e.kind() + ": " + Text.oneLine(e.detail()));
            } else {
                context.libraryEvent(e);
            }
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
            OutputFormat format = context.format("sc hub", OUTPUTS);
            if (device < 0 || device > ObjectIdentifier.WILDCARD_INSTANCE - 1) {
                throw new CliException(ExitCode.USAGE, "--device: must be 0 to 4194302");
            }
            if (maxConnections < 1 || maxConnections > 1000) {
                throw new CliException(ExitCode.USAGE, "--max-connections: must be 1 to 1000");
            }
            if (ca.size() > 8) {
                throw new CliException(ExitCode.USAGE, "--ca: at most 8 files");
            }
            if (name.isBlank() || name.length() > 64 || !name.chars().allMatch(c -> c >= 0x20 && c != 0x7f)) {
                throw new CliException(ExitCode.USAGE, "--name: 1 to 64 characters, without control characters");
            }
            if (duration != null && !Durations.within(duration, Limits.MIN_SIM_DURATION, Limits.MAX_SIM_DURATION)) {
                throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
            }
            Addresses.HostPort hp = Addresses.literalWithPort(listen, "--listen");
            if (hp.port().isEmpty()) {
                throw new CliException(ExitCode.USAGE, "--listen: give the port too, such as 192.0.2.10:4443");
            }
            int tcpPort = hp.port().getAsInt() == 0 ? freePort(hp.address()) : hp.port().getAsInt();
            Path dir = context.host().directory();
            Path cert = readable(dir.resolve(certificate), "CERTIFICATE");
            Path privateKey = readable(dir.resolve(key), "KEY-FILE");
            List<Path> cas = new ArrayList<>();
            for (Path p : ca) {
                cas.add(readable(dir.resolve(p), "--ca"));
            }
            ScHub hubSettings;
            try {
                hubSettings = ScHub.builder(hp.address(), tcpPort, cert, privateKey, cas)
                        .maxConnections(maxConnections).build();
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new CliException(ExitCode.USAGE, "the hub settings do not agree: " + Text.oneLine(e.getMessage()));
            }
            NetworkSettings base = context.session().network();
            Holder holder = new Holder();
            CountDownLatch stop = new CountDownLatch(1);
            CountDownLatch ended = new CountDownLatch(1);
            Runnable unhook = context.host().onShutdown("bacnet-sc-hub-stop", () -> {
                stop.countDown();
                Stops.awaitEnd(ended); // the command writes "stopped" and closes the hub
                holder.close();
            });
            try {
                BACnetServer server = start(base, hp.address(), hubSettings, cert, privateKey, cas, holder);
                InetSocketAddress at = server.localAddress();
                String where = "wss://" + host(at.getAddress()) + ":" + at.getPort();
                context.note("sc hub: listening on " + where + " (TLS 1.3, nodes need a certificate of "
                        + cas.size() + " CA" + (cas.size() == 1 ? "" : "s") + "); device " + device
                        + ". For a test network only. Stop with Ctrl+C.");
                event(format, "started", where);
                if (duration == null) {
                    stop.await();
                } else if (!stop.await(duration.toMillis(), TimeUnit.MILLISECONDS)) {
                    context.trace("the duration of " + Durations.format(duration) + " is over");
                }
                stopping = true;
                event(format, "stopped", where);
            } finally {
                stopping = true;
                unhook.run();
                holder.close();
                ended.countDown();
            }
            return ExitCode.SUCCESS.code();
        }

        /** What the stop action closes: the server, then the node. */
        private static final class Holder {
            private volatile BACnetServer server;
            private volatile BACnetNode node;

            synchronized void close() {
                if (server != null) {
                    server.close();
                }
                if (node != null) {
                    node.close();
                }
            }
        }

        private BACnetServer start(NetworkSettings base, InetAddress bind, ScHub hubSettings, Path cert,
                Path privateKey, List<Path> cas, Holder holder) {
            InetAddress own = bind.isAnyLocalAddress() ? InetAddress.getLoopbackAddress() : bind;
            BACnetServer server;
            try {
                SecureConnect self = SecureConnect.builder(URI.create("wss://" + host(own) + ":"
                                + hubSettings.port()), UUID.randomUUID())
                        .credentials(cert, privateKey, cas).build();
                NetworkSettings settings = new NetworkSettings(Optional.empty(), base.port(), Optional.empty(),
                        java.util.OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.of(self),
                        base.timeout(), base.retries(), base.anomalyReports());
                BACnetNode node = context.host().network().builder(settings).device(device, name)
                        .vendor(999, VENDOR_NAME).modelName(MODEL_NAME).diagnosticListener(this::libraryEvent)
                        .build();
                holder.node = node;
                server = BACnetServer.builder().node(node)
                        .networkPort(ScNetworkPort.builder(1, "SC port").certificateFiles(1).build())
                        .hub(hubSettings).diagnosticListener(this::libraryEvent).build();
                holder.server = server;
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new CliException(ExitCode.USAGE, "the hub settings do not agree: " + Text.oneLine(e.getMessage()));
            }
            try {
                server.start();
            } catch (BACnetTransportException e) {
                throw new CliException(ExitCode.NO_ANSWER, "the hub cannot start: " + Text.oneLine(e.getMessage()));
            }
            return server;
        }

        private void event(OutputFormat format, String event, String address) {
            String time = context.host().clock().instant().toString();
            if (format == OutputFormat.JSONL) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("schema", SCHEMA);
                m.put("time", time);
                m.put("event", event);
                m.put("address", address);
                context.println(Json.write(m, false));
            } else {
                context.println(time + "  " + event + "  " + address);
            }
        }
    }

    /** {@code bacnet sc cert}: test certificates for a BACnet/SC test network. */
    @Command(name = "cert", description = "Make test certificates for a BACnet/SC test network: a CA, unless DIR has "
            + "one (ca.pem and ca-key.pem), then a private key and a certificate signed by the CA for each NAME. EC "
            + "P-256 keys, ECDSA with SHA-256, for TLS servers and clients. Never use them on a site network.")
    public static final class Cert extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/sc-cert/1";
        /** The most names of one run. */
        public static final int MAX_NAMES = 64;
        /** The most days of validity. */
        public static final int MAX_DAYS = 825;

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
        private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

        @Parameters(index = "0", paramLabel = "DIR", description = "The directory of the files; made when missing.")
        private Path dir;

        @Parameters(index = "1..*", arity = "1..*", paramLabel = "NAME[=ADDRESS,...]",
                description = "A node or a hub: its name (letters, digits, '.', '-', '_'), then its IP addresses and "
                        + "more DNS names after '=', separated by commas, such as hub=192.0.2.10,hub.example. The "
                        + "files are NAME.pem and NAME-key.pem.")
        private List<String> names = new ArrayList<>();

        @Option(names = "--days", paramLabel = "N", description = "The validity of the certificates, 1 to 825 days. "
                + "Default: 30.")
        private int days = 30;

        @Option(names = "--ca-name", paramLabel = "TEXT", description = "The name of a new CA. Default: bacnet test "
                + "CA.")
        private String caName = "bacnet test CA";

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Cert(Context context) {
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
        public Integer call() {
            OutputFormat format = context.format("sc cert", OUTPUTS);
            if (days < 1 || days > MAX_DAYS) {
                throw new CliException(ExitCode.USAGE, "--days: must be 1 to " + MAX_DAYS);
            }
            if (names.size() > MAX_NAMES) {
                throw new CliException(ExitCode.USAGE, "at most " + MAX_NAMES + " names in one run");
            }
            if (caName.isBlank() || caName.length() > 64 || !caName.chars().allMatch(c -> c >= 0x20 && c < 0x7f)) {
                throw new CliException(ExitCode.USAGE, "--ca-name: 1 to 64 ASCII characters");
            }
            List<TestCertificates.Subject> subjects = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (String n : names) {
                TestCertificates.Subject s = subject(n);
                if (!seen.add(s.name()) || s.name().equals("ca")) {
                    throw new CliException(ExitCode.USAGE, "the name '" + Text.escape(s.name()) + "' is given twice, "
                            + "or is 'ca'");
                }
                subjects.add(s);
            }
            Path d = context.host().directory().resolve(dir);
            Path caCert = d.resolve("ca.pem");
            Path caKey = d.resolve("ca-key.pem");
            boolean reuse = Files.exists(caCert) || Files.exists(caKey);
            if (reuse && !(Files.isRegularFile(caCert) && Files.isRegularFile(caKey))) {
                throw new CliException(ExitCode.USAGE, d + " has only one of ca.pem and ca-key.pem: give both, or "
                        + "neither");
            }
            for (TestCertificates.Subject s : subjects) {
                for (Path p : List.of(d.resolve(s.name() + ".pem"), d.resolve(s.name() + "-key.pem"))) {
                    if (Files.exists(p)) {
                        throw new CliException(ExitCode.USAGE, p + " exists already: the command never overwrites a "
                                + "file. Remove it, or choose another name");
                    }
                }
            }
            Instant now = context.host().clock().instant();
            Instant from = now.minus(Duration.ofHours(1));
            Instant to = now.plus(Duration.ofDays(days));
            List<Map<String, Object>> made = new ArrayList<>();
            try {
                SecureFiles.directories(d);
                TestCertificates.Issued ca;
                if (reuse) {
                    ca = TestCertificates.read(SecureFiles.read(caCert, 1 << 20), SecureFiles.read(caKey, 1 << 20));
                    Instant caEnd = ca.certificate().getNotAfter().toInstant();
                    if (caEnd.isBefore(to)) {
                        to = caEnd;
                        context.note("note: the certificates end with the CA, on " + caEnd);
                    }
                    if (!to.isAfter(now)) {
                        throw new CliException(ExitCode.USAGE, "the CA in " + caCert + " has expired");
                    }
                } else {
                    ca = TestCertificates.ca(caName, from, to);
                    SecureFiles.write(caKey, TestCertificates.pem(ca.key()));
                    writeNew(caCert, TestCertificates.pem(ca.certificate()));
                }
                made.add(entry("ca", caCert, caKey, List.of(), ca.certificate().getNotAfter().toInstant(), !reuse));
                for (TestCertificates.Subject s : subjects) {
                    TestCertificates.Issued c = TestCertificates.issue(ca, s, from, to);
                    Path keyFile = d.resolve(s.name() + "-key.pem");
                    Path certFile = d.resolve(s.name() + ".pem");
                    SecureFiles.write(keyFile, TestCertificates.pem(c.key()));
                    writeNew(certFile, TestCertificates.pem(c.certificate()));
                    List<String> san = new ArrayList<>();
                    san.add(s.name());
                    san.addAll(s.dns());
                    s.addresses().forEach(a -> san.add(host(a)));
                    made.add(entry(s.name(), certFile, keyFile, san, c.certificate().getNotAfter().toInstant(), true));
                }
            } catch (IOException e) {
                throw new CliException(ExitCode.INTERNAL, "the files cannot be written in " + d + ": "
                        + SecureFiles.reason(e));
            } catch (GeneralSecurityException e) {
                throw new CliException(reuse ? ExitCode.USAGE : ExitCode.INTERNAL, (reuse ? "the CA in " + d
                        + " cannot be used: " : "the certificates cannot be made: ") + Text.oneLine(e.getMessage()));
            }
            context.note("note: test certificates: never use them on a site network. Keep the *-key.pem files "
                    + "readable by you only.");
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("dir", d.toString());
                doc.put("certificates", made);
                context.println(Json.write(doc, true));
            } else {
                Table t = new Table("NAME", "CERTIFICATE", "KEY", "NAMES", "UNTIL", "NEW");
                for (Map<String, Object> m : made) {
                    t.row((String) m.get("name"), (String) m.get("certificate"), (String) m.get("key"),
                            String.join(",", castList(m.get("san"))), (String) m.get("notAfter"),
                            Boolean.TRUE.equals(m.get("created")) ? "yes" : "no");
                }
                context.print(t.render());
            }
            return ExitCode.SUCCESS.code();
        }

        @SuppressWarnings("unchecked")
        private static List<String> castList(Object o) {
            return (List<String>) o;
        }

        private static Map<String, Object> entry(String name, Path cert, Path key, List<String> san, Instant until,
                boolean created) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("certificate", cert.toString());
            m.put("key", key.toString());
            m.put("san", san);
            m.put("notAfter", until.toString());
            m.put("created", created);
            return m;
        }

        private static void writeNew(Path file, String text) throws IOException {
            Files.writeString(file, text, StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
        }

        static TestCertificates.Subject subject(String text) {
            int eq = text.indexOf('=');
            String name = eq < 0 ? text : text.substring(0, eq);
            if (!NAME.matcher(name).matches()) {
                throw new CliException(ExitCode.USAGE, "'" + Text.escape(name) + "' is not a name: use letters, "
                        + "digits, '.', '-' and '_', at most 64");
            }
            List<String> dns = new ArrayList<>();
            List<InetAddress> addresses = new ArrayList<>();
            if (eq >= 0) {
                for (String item : text.substring(eq + 1).split(",", -1)) {
                    String i = item.strip();
                    if (i.matches("[0-9.]+") || i.contains(":")) {
                        addresses.add(Addresses.literal(i, name));
                    } else if (dnsName(i)) {
                        dns.add(i);
                    } else {
                        throw new CliException(ExitCode.USAGE, name + ": '" + Text.escape(i) + "' is not an IP "
                                + "address or a DNS name");
                    }
                }
                if (dns.size() + addresses.size() > 16) {
                    throw new CliException(ExitCode.USAGE, name + ": at most 16 addresses and names");
                }
            }
            return new TestCertificates.Subject(name, dns, addresses);
        }
    }

    /**
     * Whether a text is a DNS name: labels of 1 to 63 letters, digits and hyphens, not at the start or the end of a
     * label, separated by dots, at most 253 characters. A loop, not a regular expression, so that no text makes the
     * check slow.
     */
    static boolean dnsName(String text) {
        if (text.isEmpty() || text.length() > 253) {
            return false;
        }
        int label = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '.') {
                if (label == 0 || text.charAt(i - 1) == '-') {
                    return false;
                }
                label = 0;
            } else if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
                if (c == '-' && label == 0 || ++label > 63) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return label > 0 && text.charAt(text.length() - 1) != '-';
    }

    /** A free TCP port of an address, for {@code --listen ADDRESS:0}: the node of the hub needs it before the start. */
    private static int freePort(InetAddress address) {
        try (ServerSocketChannel s = ServerSocketChannel.open()) {
            s.bind(new InetSocketAddress(address, 0), 1);
            return ((InetSocketAddress) s.getLocalAddress()).getPort();
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "--listen: no free port on " + host(address) + ": "
                    + Text.oneLine(e.getMessage()));
        }
    }

    private static Path readable(Path p, String what) {
        if (!Files.isRegularFile(p) || !Files.isReadable(p)) {
            throw new CliException(ExitCode.USAGE, what + ": " + p + " is not a file that can be read");
        }
        return p;
    }

    private static String host(InetAddress a) {
        return a instanceof Inet6Address ? "[" + a.getHostAddress() + "]" : a.getHostAddress();
    }
}
