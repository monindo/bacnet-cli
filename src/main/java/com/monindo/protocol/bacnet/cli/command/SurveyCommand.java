package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletionStage;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet survey}: what a site has, and the problems that the network shows. Read-only. */
@Command(name = "survey", description = "Survey a site, read-only: the devices with their vendor, model and firmware, "
        + "the networks and routers, and the problems that discovery and the routers show. --deep also counts the "
        + "objects of each type, runs the checks of 'bacnet audit health' and looks for BBMDs. Writes a report in "
        + "JSON, Markdown or HTML.")
public final class SurveyCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/survey/1";
    /** The most addresses that a deep survey asks for a broadcast distribution table. */
    static final int MAX_BBMD_PROBES = 64;

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.MD);

    @Option(names = "--deep", description = "Also read the object list of each device, run the health checks, and ask "
            + "each device address on this network for a broadcast distribution table.")
    private boolean deep;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to wait for the answers to the discovery, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--report", paramLabel = "FILE",
            description = "Also write the report to this file: .html, .md or .json.")
    private Path report;

    @Option(names = "--force", description = "With --report: replace the file if it exists.")
    private boolean force;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public SurveyCommand(Context context) {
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
        OutputFormat format = context.format("survey", OUTPUTS);
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        String kind = null;
        if (report != null) {
            Path file = report.getFileName();
            String n = file == null ? "" : Ascii.lower(file.toString());
            kind = n.endsWith(".html") || n.endsWith(".htm") ? "html" : n.endsWith(".md") ? "md"
                    : n.endsWith(".json") ? "json" : null;
            if (kind == null) {
                throw new CliException(ExitCode.USAGE, "--report: the file name ends with .html, .md or .json");
            }
        } else if (force) {
            throw new CliException(ExitCode.USAGE, "--force goes with --report");
        }
        Map<String, Object> doc = survey(window);
        String json = Json.write(doc, true);
        if (report != null) {
            String text = switch (kind) {
                case "html" -> SurveyReport.html(doc);
                case "md" -> SurveyReport.markdown(doc);
                default -> json + "\n";
            };
            Path path = context.host().directory().resolve(report);
            FileTransfer.writeLocal(path, text.getBytes(StandardCharsets.UTF_8), force);
            context.note("wrote " + path);
        }
        switch (format) {
            case JSON -> context.println(json);
            case MD -> context.print(SurveyReport.markdown(doc));
            default -> summary(doc);
        }
        return ExitCode.SUCCESS.code();
    }

    private Map<String, Object> survey(Duration window) throws BACnetException, InterruptedException {
        Session session = context.session();
        List<SiteCache.Device> known = session.cachedDevices();
        context.note("Who-Is, Who-Is-Router-To-Network and What-Is-Network-Number, waiting "
                + Durations.format(window) + " for the answers");
        CompletionStage<List<RouterAnnouncement>> routerStage = session.client().discoverRouters(window);
        CompletionStage<Optional<NetworkNumber>> numberStage = session.client().discoverNetworkNumber(window);
        List<DiscoveredDevice> found = new ArrayList<>(session.await(session.client().discover(window), window));
        List<RouterAnnouncement> routers = new ArrayList<>(session.await(routerStage, window));
        Optional<NetworkNumber> local = session.await(numberStage, window);
        found.sort((a, b) -> Integer.compare(a.device().instance(), b.device().instance()));
        List<String> warnings = new ArrayList<>();
        if (found.size() > Limits.DEVICES) {
            warnings.add(found.size() + " devices answered; the first " + Limits.DEVICES + " are surveyed");
            found = found.subList(0, Limits.DEVICES);
        }
        List<AuditHealthCommand.Finding> findings = new ArrayList<>();
        Set<Integer> answered = new LinkedHashSet<>();
        found.forEach(d -> answered.add(d.device().instance()));
        for (SiteCache.Device k : known) {
            if (!answered.contains(k.instance())) {
                findings.add(new AuditHealthCommand.Finding(k.instance(), "silent", "in the cache of the site, seen "
                        + k.seen() + ", but no answer to Who-Is"));
            }
        }
        Map<Integer, Set<String>> reach = new TreeMap<>();
        List<Object> routerList = new ArrayList<>();
        for (RouterAnnouncement r : routers) {
            routerList.add(Map.of("address", r.router().toString(), "networks", List.copyOf(r.networks())));
            for (int n : r.networks()) {
                reach.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(r.router().toString());
            }
        }
        reach.forEach((n, via) -> {
            if (via.size() > 1) {
                findings.add(new AuditHealthCommand.Finding(-1, "network-routers", "network " + n
                        + " is reached through " + via.size() + " routers"));
            }
        });
        List<Object> devices = new ArrayList<>();
        Map<String, Integer> vendors = new TreeMap<>();
        Map<Integer, AuditHealthCommand.Measure> measures = new TreeMap<>();
        for (DiscoveredDevice d : found) {
            context.host().progress().step("device", devices.size(), found.size());
            Map<String, Object> dm = device(d, vendors);
            if (deep) {
                deep(d, dm, measures, findings);
            }
            devices.add(dm);
        }
        session.changedAddresses().forEach(e -> findings.add(new AuditHealthCommand.Finding(-1, "two-addresses",
                Text.oneLine(e.detail()) + " to " + e.optionalPeer().map(Object::toString).orElse("?"))));
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        doc.put("taken", Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString());
        doc.put("site", session.profile().map(p -> (Object) p.name()).orElse(null));
        doc.put("deep", deep);
        doc.put("localNetwork", local.map(n -> (Object) n.number()).orElse(null));
        doc.put("routers", routerList);
        Set<Integer> networks = new java.util.TreeSet<>(reach.keySet());
        local.ifPresent(n -> networks.add(n.number()));
        found.stream().filter(d -> d.address().isRemote()).forEach(d -> networks.add(d.address().network()));
        doc.put("networks", List.copyOf(networks));
        doc.put("bbmds", deep ? bbmds(found) : null);
        doc.put("vendors", vendors);
        doc.put("devices", devices);
        doc.put("findings", findings.stream().map(f -> {
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("device", f.device() < 0 ? null : f.device());
            fm.put("check", f.check());
            fm.put("detail", f.detail());
            return (Object) fm;
        }).toList());
        doc.put("warnings", warnings);
        return doc;
    }

    private Map<String, Object> device(DiscoveredDevice d, Map<String, Integer> vendors) throws InterruptedException {
        ObjectIdentifier self = ObjectIdentifier.of(ObjectType.DEVICE, d.device().instance());
        Map<String, Object> dm = new LinkedHashMap<>();
        dm.put("device", d.device().instance());
        dm.put("address", d.address().toString());
        dm.put("vendorId", d.vendorId());
        dm.put("maxApdu", d.maxApduLength());
        dm.put("segmentation", DiscoverCommand.segmentationText(d.segmentation()));
        List<PropertyIdentifier> props = List.of(PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.VENDOR_NAME,
                PropertyIdentifier.MODEL_NAME, PropertyIdentifier.FIRMWARE_REVISION,
                PropertyIdentifier.APPLICATION_SOFTWARE_VERSION, PropertyIdentifier.PROTOCOL_REVISION,
                PropertyIdentifier.LOCATION, PropertyIdentifier.DESCRIPTION);
        List<String> keys = List.of("name", "vendor", "model", "firmware", "software", "protocolRevision", "location",
                "description");
        try {
            List<PropertyResult> r = Reads.batch(context, d.device(), props.stream().map(p -> Reads.ref(self, p))
                    .toList());
            for (int i = 0; i < props.size(); i++) {
                Object v = r.get(i).value().map(SurveyCommand::text).orElse(null);
                dm.put(keys.get(i), v);
            }
            dm.put("error", null);
        } catch (BACnetException e) {
            keys.forEach(k -> dm.put(k, null));
            dm.put("error", Failure.text(e));
        }
        String vendor = dm.get("vendor") instanceof String s ? s : "vendor " + d.vendorId();
        vendors.merge(vendor, 1, Integer::sum);
        return dm;
    }

    private static Object text(BACnetValue v) {
        if (v instanceof BACnetValue.CharacterString c) {
            return Text.oneLine(c.text());
        }
        if (v instanceof BACnetValue.Unsigned u) {
            return u.value();
        }
        return Text.oneLine(Values.plain(v));
    }

    private void deep(DiscoveredDevice d, Map<String, Object> dm, Map<Integer, AuditHealthCommand.Measure> measures,
            List<AuditHealthCommand.Finding> findings) throws InterruptedException {
        Session session = context.session();
        AuditHealthCommand.Measure m = AuditHealthCommand.measure(measures, d.device().instance());
        m.segmentation = DiscoverCommand.segmentationText(d.segmentation());
        m.maxApdu = d.maxApduLength();
        try {
            AuditHealthCommand.check(context, d.device(), m, Duration.ofSeconds(1), Duration.ofSeconds(60), findings);
        } catch (BACnetException e) {
            findings.add(new AuditHealthCommand.Finding(d.device().instance(), "silent", "no answer to ReadProperty: "
                    + Failure.text(e)));
        }
        dm.put("responseMs", m.responseMs);
        dm.put("driftMs", m.driftMs);
        Map<String, Integer> types = new TreeMap<>();
        try {
            List<ObjectIdentifier> list = session.await(session.client().readObjectList(d.device()));
            for (ObjectIdentifier o : list) {
                types.merge(o.type().name(), 1, Integer::sum);
            }
            dm.put("objects", list.size());
        } catch (BACnetException e) {
            dm.put("objects", null);
            findings.add(new AuditHealthCommand.Finding(d.device().instance(), "object-list", "Object_List cannot be "
                    + "read: " + Failure.text(e)));
        }
        dm.put("types", types);
    }

    private List<Object> bbmds(List<DiscoveredDevice> found) throws InterruptedException {
        Session session = context.session();
        Map<InetSocketAddress, CompletionStage<List<BroadcastDistributionEntry>>> probes = new LinkedHashMap<>();
        for (DiscoveredDevice d : found) {
            InetSocketAddress a = d.address().socketAddress();
            if (a == null || d.address().isRemote() || probes.containsKey(a)) {
                continue;
            }
            if (probes.size() >= MAX_BBMD_PROBES) {
                context.note("note: the BBMD probe stops at " + MAX_BBMD_PROBES + " addresses");
                break;
            }
            probes.put(a, session.client().readBroadcastDistributionTable(a));
        }
        List<Object> out = new ArrayList<>();
        for (Map.Entry<InetSocketAddress, CompletionStage<List<BroadcastDistributionEntry>>> e : probes.entrySet()) {
            try {
                List<BroadcastDistributionEntry> bdt = session.await(e.getValue());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("address", e.getKey().getAddress().getHostAddress() + ":" + e.getKey().getPort());
                m.put("bdt", bdt.stream().map(b -> (Object) (b.address().getAddress().getHostAddress() + ":"
                        + b.address().getPort() + "/" + b.mask().getHostAddress())).toList());
                out.add(m);
            } catch (BACnetException ex) {
                context.trace("no BDT at " + e.getKey() + ": " + ex.getMessage());
            }
        }
        return out;
    }

    private void summary(Map<String, Object> doc) {
        context.println("local network: " + (doc.get("localNetwork") == null ? "no answer" : doc.get("localNetwork")));
        context.println("networks: " + doc.get("networks"));
        context.println("routers: " + ((List<?>) doc.get("routers")).size());
        Table t = new Table("DEVICE", "NAME", "VENDOR", "MODEL", "FIRMWARE", "ADDRESS");
        for (Object o : (List<?>) doc.get("devices")) {
            Map<?, ?> d = (Map<?, ?>) o;
            t.row(d.get("device"), cell(d.get("name")), cell(d.get("vendor")), cell(d.get("model")),
                    cell(d.get("firmware")), d.get("address"));
        }
        context.print(t.render());
        List<?> findings = (List<?>) doc.get("findings");
        context.println(findings.isEmpty() ? "no finding" : findings.size() + " findings:");
        for (Object o : findings) {
            Map<?, ?> f = (Map<?, ?>) o;
            context.println("  " + (f.get("device") == null ? "network" : "device " + f.get("device")) + ": "
                    + f.get("check") + ": " + f.get("detail"));
        }
    }

    private static String cell(Object o) {
        return o == null ? "-" : o.toString();
    }
}
