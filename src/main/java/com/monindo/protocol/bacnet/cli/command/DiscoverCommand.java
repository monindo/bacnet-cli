package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Flow;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet discover}: the devices that answer a Who-Is. */
@Command(name = "discover", description = "Find the devices: send a Who-Is and list the devices that answer. "
        + "Warns about duplicate instances and addresses. Fills the cache.")
public final class DiscoverCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/discover/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
            OutputFormat.CSV);
    private static final Pattern RANGE = Pattern.compile("([0-9]{1,7})(?:-([0-9]{1,7}))?");
    private static final List<PropertyIdentifier> DEEP = List.of(PropertyIdentifier.OBJECT_NAME,
            PropertyIdentifier.VENDOR_NAME, PropertyIdentifier.MODEL_NAME, PropertyIdentifier.FIRMWARE_REVISION,
            PropertyIdentifier.APPLICATION_SOFTWARE_VERSION, PropertyIdentifier.PROTOCOL_REVISION,
            PropertyIdentifier.LOCATION, PropertyIdentifier.DESCRIPTION);

    @Parameters(index = "0", arity = "0..1", paramLabel = "LOW-HIGH",
            description = "Only the instances in this range, such as 1000-1999, or one instance.")
    private String range;

    @Option(names = "--network", paramLabel = "N",
            description = "Ask only the devices of this remote network, 1 to 65534, through its routers.")
    private Integer network;

    @Option(names = "--deep", description = "Also read the name, vendor, model, firmware, application version, "
            + "protocol revision, location and description of each device.")
    private boolean deep;

    @Option(names = "--max", paramLabel = "N",
            description = "The most devices in the output, 1 to 100000. Default: 5000; beyond it, exit code 6.")
    private Integer max;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to collect the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public DiscoverCommand(Context context) {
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

    /** The devices of each I-Am, during the window, to find duplicates; bounded. */
    private static final class Announcements implements Flow.Subscriber<DiscoveredDevice> {
        private final List<DiscoveredDevice> seen = new ArrayList<>();
        private Flow.Subscription subscription;

        @Override
        public synchronized void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public synchronized void onNext(DiscoveredDevice d) {
            if (seen.size() < 2 * Limits.MAX_DEVICES) {
                seen.add(d);
            }
        }

        @Override
        public void onError(Throwable t) {
            // the warnings are a help only
        }

        @Override
        public void onComplete() {
            // nothing to do
        }

        synchronized List<DiscoveredDevice> stop() {
            if (subscription != null) {
                subscription.cancel();
            }
            return List.copyOf(seen);
        }
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("discover", OUTPUTS);
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        int low = 0;
        int high = ObjectIdentifier.WILDCARD_INSTANCE;
        if (range != null) {
            Matcher m = RANGE.matcher(range);
            if (!m.matches()) {
                throw new CliException(ExitCode.USAGE, "'" + Text.escape(range) + "' is not a range: give LOW-HIGH, "
                        + "such as 1000-1999");
            }
            low = Integer.parseInt(m.group(1));
            high = m.group(2) == null ? low : Integer.parseInt(m.group(2));
            if (low > high || high > 4_194_302) {
                throw new CliException(ExitCode.USAGE, "the range must go from low to high, 0 to 4194302");
            }
        }
        int limit = max == null ? Limits.DEVICES : max;
        if (limit < 1 || limit > Limits.MAX_DEVICES) {
            throw new CliException(ExitCode.USAGE, "--max: must be 1 to " + Limits.MAX_DEVICES);
        }
        if (network != null && (network < 1 || network > 65_534 || range != null)) {
            throw new CliException(ExitCode.USAGE, "--network: 1 to 65534, without a range");
        }
        Session session = context.session();
        BACnetClient client = session.client();
        Announcements announcements = new Announcements();
        client.discoveredDevices().subscribe(announcements);
        context.note("Who-Is" + (range != null ? " " + low + "-" + high : "") + (network != null ? " on network "
                + network : "") + ", waiting " + Durations.format(window) + " for the answers");
        List<DiscoveredDevice> found;
        try {
            found = session.await(network != null ? client.discoverNetwork(network, window)
                    : range != null ? client.discover(low, high, window) : client.discover(window), window);
        } finally {
            warnDuplicates(announcements.stop());
        }
        List<DiscoveredDevice> sorted = new ArrayList<>(found);
        sorted.sort(Comparator.comparingInt(d -> d.device().instance()));
        boolean truncated = sorted.size() > limit;
        if (truncated) {
            sorted = sorted.subList(0, limit);
        }
        Map<Integer, Map<String, BACnetValue>> details = new HashMap<>();
        Set<Integer> failed = new LinkedHashSet<>();
        if (deep) {
            int step = 0;
            for (DiscoveredDevice d : sorted) {
                context.host().progress().step("device", step++, sorted.size());
                try {
                    List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
                    for (PropertyIdentifier p : DEEP) {
                        refs.add(Reads.ref(d.device().objectIdentifier(), p));
                    }
                    Map<String, BACnetValue> m = new HashMap<>();
                    for (PropertyResult r : Reads.batch(context, d.device(), refs)) {
                        r.value().ifPresent(v -> m.put(r.reference().property().name(), v));
                    }
                    details.put(d.device().instance(), m);
                } catch (BACnetException e) {
                    failed.add(d.device().instance());
                    context.note("warning: device " + d.device().instance() + " did not answer the reads: "
                            + Text.oneLine(e.getMessage()));
                }
            }
        }
        List<SiteCache.Device> entries = new ArrayList<>();
        for (DiscoveredDevice d : sorted) {
            entries.add(new SiteCache.Device(d.device().instance(), d.address(),
                    text(details.get(d.device().instance()), "object-name"), d.vendorId(), d.maxApduLength(),
                    segmentation(d), d.lastSeen()));
        }
        session.cacheDevices(entries);
        write(format, sorted, details, truncated ? limit : 0);
        if (sorted.isEmpty()) {
            context.note("no device answered. Check --bind and --broadcast, or run 'bacnet doctor'");
        }
        if (truncated) {
            context.note("note: " + found.size() + " devices answered; the output has the first " + limit);
            return ExitCode.PARTIAL.code();
        }
        return failed.isEmpty() ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    private void warnDuplicates(List<DiscoveredDevice> seen) {
        Map<Integer, Set<BACnetAddress>> byInstance = new LinkedHashMap<>();
        Map<BACnetAddress, Set<Integer>> byAddress = new LinkedHashMap<>();
        for (DiscoveredDevice d : seen) {
            byInstance.computeIfAbsent(d.device().instance(), k -> new LinkedHashSet<>()).add(d.address());
            byAddress.computeIfAbsent(d.address(), k -> new LinkedHashSet<>()).add(d.device().instance());
        }
        byInstance.forEach((i, a) -> {
            if (a.size() > 1) {
                context.note("warning: device instance " + i + " answers from " + a.size() + " addresses: " + a
                        + ". Each device of a site needs its own instance");
            }
        });
        byAddress.forEach((a, i) -> {
            if (i.size() > 1) {
                context.note("warning: the address " + a + " answers for " + i.size() + " instances: " + i);
            }
        });
    }

    private static String segmentation(DiscoveredDevice d) {
        return segmentationText(d.segmentation());
    }

    /** The text of a segmentation in the outputs: {@code both}, {@code transmit}, {@code receive}, {@code none}. */
    static String segmentationText(Segmentation s) {
        return s.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static Optional<String> text(Map<String, BACnetValue> m, String key) {
        if (m == null || !(m.get(key) instanceof BACnetValue.CharacterString c)) {
            return Optional.empty();
        }
        return Optional.of(c.text());
    }

    private void write(OutputFormat format, List<DiscoveredDevice> devices,
            Map<Integer, Map<String, BACnetValue>> details, int truncated) {
        switch (format) {
            case JSON -> {
                List<Object> list = new ArrayList<>();
                for (DiscoveredDevice d : devices) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("instance", d.device().instance());
                    m.put("address", SiteCache.address(d.address()));
                    m.put("vendorId", d.vendorId());
                    m.put("maxApdu", d.maxApduLength());
                    m.put("segmentation", segmentation(d));
                    if (deep) {
                        Map<String, BACnetValue> det = details.getOrDefault(d.device().instance(), Map.of());
                        Map<String, Object> props = new LinkedHashMap<>();
                        for (PropertyIdentifier p : DEEP) {
                            props.put(p.name(), Optional.ofNullable(det.get(p.name())).map(Values::json).orElse(null));
                        }
                        m.put("properties", props);
                    }
                    list.add(m);
                }
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("devices", list);
                if (truncated > 0) {
                    doc.put("truncated", Map.of("limit", truncated));
                }
                context.println(Json.write(doc, true));
            }
            case CSV -> {
                context.print(Csv.line(List.of("instance", "address", "name", "vendor-id", "max-apdu",
                        "segmentation")));
                for (DiscoveredDevice d : devices) {
                    context.print(Csv.line(Arrays.asList(d.device().instance(), d.address().toString(),
                            text(details.get(d.device().instance()), "object-name").map(Text::escape).orElse(null),
                            d.vendorId(), d.maxApduLength(), segmentation(d))));
                }
            }
            default -> {
                Table t = deep ? new Table("INSTANCE", "ADDRESS", "NAME", "VENDOR", "MODEL", "FIRMWARE")
                        : new Table("INSTANCE", "ADDRESS", "VENDOR-ID", "MAX-APDU", "SEGMENTATION");
                for (DiscoveredDevice d : devices) {
                    Map<String, BACnetValue> det = details.get(d.device().instance());
                    if (deep) {
                        t.row(d.device().instance(), d.address(), text(det, "object-name").orElse(""),
                                text(det, "vendor-name").orElse(""), text(det, "model-name").orElse(""),
                                text(det, "firmware-revision").orElse(""));
                    } else {
                        t.row(d.device().instance(), d.address(), d.vendorId(), d.maxApduLength(), segmentation(d));
                    }
                }
                context.print(t.render());
            }
        }
    }
}
