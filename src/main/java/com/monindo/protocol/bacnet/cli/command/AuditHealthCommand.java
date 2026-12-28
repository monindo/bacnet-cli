package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.RouterAnnouncement;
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
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet audit health}: the problems of a site that the network shows. */
@Command(name = "health", description = "Check the devices: silent devices, slow answers, time drift, devices that "
        + "answer from two addresses (one instance used twice, or a device that moved), networks reached through "
        + "several routers, and devices that cannot segment but have an Object_List too long for one answer.")
public final class AuditHealthCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/audit-health/1";
    /** The reads of Object_Name that time one device. */
    static final int SAMPLES = 3;
    /** The octets of one object identifier in an Object_List answer, and of the answer around the list. */
    static final int ID_OCTETS = 5;
    /** The octets of a ReadProperty answer around the value. */
    static final int ANSWER_OCTETS = 20;

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE", arity = "0..*",
            description = "The devices: instances (1001), @Name, aliases of the site, or addresses.")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a discovery, and the devices of the cache of the "
            + "site that do not answer.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to wait for the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--slow", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "An answer slower than this is a finding, 100ms to 60s. Default: 1s.")
    private Duration slow;

    @Option(names = "--drift", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "A clock that differs more than this is a finding, 1s to 1d. Default: 60s.")
    private Duration drift;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuditHealthCommand(Context context) {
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

    /**
     * One finding.
     *
     * @param device the device, or -1 for the network
     * @param check the check: {@code silent}, {@code slow}, {@code time-drift}, {@code two-addresses},
     *        {@code network-routers}, {@code object-list-too-long}
     * @param detail what was seen, escaped
     */
    record Finding(int device, String check, String detail) {
    }

    /** What the checks measured on one device. */
    static final class Measure {
        int device;
        String address;
        Long responseMs;
        Long driftMs;
        String segmentation;
        Integer maxApdu;
        Long objects;
        String error;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("audit health", OUTPUTS);
        Duration slowLimit = slow == null ? Duration.ofSeconds(1) : slow;
        if (!Durations.within(slowLimit, Duration.ofMillis(100), Duration.ofSeconds(60))) {
            throw new CliException(ExitCode.USAGE, "--slow: must be 100ms to 60s");
        }
        Duration driftLimit = drift == null ? Duration.ofSeconds(60) : drift;
        if (!Durations.within(driftLimit, Duration.ofSeconds(1), Duration.ofDays(1))) {
            throw new CliException(ExitCode.USAGE, "--drift: must be 1s to 1d");
        }
        AlarmsCommand.requireTargets(devices, all, "audit health");
        Session session = context.session();
        List<Finding> findings = new ArrayList<>();
        Map<Integer, Measure> measures = new TreeMap<>();
        List<DeviceIdentifier> targets = new ArrayList<>();
        if (all) {
            Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
            if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
                throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
            }
            List<SiteCache.Device> known = session.cachedDevices();
            context.note("Who-Is and Who-Is-Router-To-Network, waiting " + Durations.format(window)
                    + " for the answers");
            var routers = session.client().discoverRouters(window);
            List<DiscoveredDevice> found = new ArrayList<>(session.await(session.client().discover(window), window));
            found.sort((a, b) -> Integer.compare(a.device().instance(), b.device().instance()));
            if (found.size() > Limits.DEVICES) {
                found = found.subList(0, Limits.DEVICES);
            }
            Set<Integer> answered = new LinkedHashSet<>();
            for (DiscoveredDevice d : found) {
                answered.add(d.device().instance());
                targets.add(d.device());
                Measure m = measure(measures, d.device().instance());
                m.address = d.address().toString();
                m.segmentation = DiscoverCommand.segmentationText(d.segmentation());
                m.maxApdu = d.maxApduLength();
            }
            for (SiteCache.Device k : known) {
                if (!answered.contains(k.instance())) {
                    findings.add(new Finding(k.instance(), "silent", "in the cache of the site, seen " + k.seen()
                            + ", but no answer to Who-Is"));
                    measure(measures, k.instance()).error = "no answer to Who-Is";
                }
            }
            Map<Integer, Set<BACnetAddress>> reach = new TreeMap<>();
            for (RouterAnnouncement r : session.await(routers, window)) {
                for (int n : r.networks()) {
                    reach.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(r.router());
                }
            }
            reach.forEach((n, via) -> {
                if (via.size() > 1) {
                    findings.add(new Finding(-1, "network-routers", "network " + n + " is reached through "
                            + via.size() + " routers"));
                }
            });
        } else {
            Devices names = new Devices(context);
            Set<DeviceIdentifier> set = new LinkedHashSet<>();
            for (String d : devices) {
                set.add(names.resolve(d, false, Optional.empty()).device());
            }
            targets.addAll(set);
        }
        int failed = 0;
        int step = 0;
        for (DeviceIdentifier dev : targets) {
            context.host().progress().step("device", step++, targets.size());
            Measure m = measure(measures, dev.instance());
            try {
                check(context, dev, m, slowLimit, driftLimit, findings);
            } catch (BACnetException e) {
                failed++;
                m.error = Failure.text(e);
                findings.add(new Finding(dev.instance(), "silent", "no answer to ReadProperty: " + Failure.text(e)));
            }
        }
        for (DiagnosticEvent e : session.changedAddresses()) {
            findings.add(new Finding(-1, "two-addresses", Text.oneLine(e.detail()) + " to "
                    + e.optionalPeer().map(Object::toString).orElse("?")));
        }
        write(format, measures, findings);
        return failed == 0 ? ExitCode.SUCCESS.code() : Failure.exit(targets.size() - failed, ExitCode.NO_ANSWER);
    }

    static Measure measure(Map<Integer, Measure> measures, int device) {
        return measures.computeIfAbsent(device, k -> {
            Measure m = new Measure();
            m.device = k;
            return m;
        });
    }

    /**
     * The checks of one device: the time of an answer, the segmentation and the length of Object_List, the drift of
     * the clock.
     *
     * @param context the run
     * @param dev the device
     * @param m receives the measures
     * @param slowLimit the slowest answer without a finding
     * @param driftLimit the largest drift without a finding
     * @param findings receives the findings
     * @throws BACnetException when the device does not answer a ReadProperty
     */
    static void check(Context context, DeviceIdentifier dev, Measure m, Duration slowLimit, Duration driftLimit,
            List<Finding> findings) throws BACnetException, InterruptedException {
        Session session = context.session();
        ObjectIdentifier self = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        long[] times = new long[SAMPLES];
        for (int i = 0; i < SAMPLES; i++) {
            long t0 = System.nanoTime();
            session.await(session.client().readProperty(dev, self, PropertyIdentifier.OBJECT_NAME));
            times[i] = (System.nanoTime() - t0) / 1_000_000;
        }
        Arrays.sort(times);
        m.responseMs = times[SAMPLES / 2];
        if (m.responseMs > slowLimit.toMillis()) {
            findings.add(new Finding(dev.instance(), "slow", "answers in " + m.responseMs + " ms (median of "
                    + SAMPLES + ")"));
        }
        List<PropertyResult> r = Reads.batch(context, dev, List.of(
                Reads.ref(self, PropertyIdentifier.SEGMENTATION_SUPPORTED),
                Reads.ref(self, PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED),
                Map.entry(self, PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0))));
        r.get(0).value().filter(v -> v instanceof BACnetValue.Enumerated).ifPresent(v -> m.segmentation =
                DiscoverCommand.segmentationText(com.monindo.protocol.bacnet.Segmentation.fromValue(
                        (int) ((BACnetValue.Enumerated) v).value())));
        r.get(1).value().filter(v -> v instanceof BACnetValue.Unsigned).ifPresent(v -> m.maxApdu =
                (int) Math.min(Integer.MAX_VALUE, ((BACnetValue.Unsigned) v).value()));
        r.get(2).value().filter(v -> v instanceof BACnetValue.Unsigned).ifPresent(v -> m.objects =
                ((BACnetValue.Unsigned) v).value());
        boolean segments = m.segmentation == null || !m.segmentation.equals(
                DiscoverCommand.segmentationText(com.monindo.protocol.bacnet.Segmentation.NONE));
        if (!segments && m.maxApdu != null && m.objects != null
                && m.objects * ID_OCTETS + ANSWER_OCTETS > m.maxApdu) {
            findings.add(new Finding(dev.instance(), "object-list-too-long", m.objects + " objects do not fit in "
                    + "one answer of " + m.maxApdu + " octets, and the device does not segment: a client must read "
                    + "Object_List one index at a time"));
        }
        try {
            TimeSyncCommand.Drift d = TimeSyncCommand.drift(context, dev, false);
            m.driftMs = d.drift().toMillis();
            if (d.drift().abs().minus(d.uncertainty()).compareTo(driftLimit) > 0) {
                findings.add(new Finding(dev.instance(), "time-drift", "the clock differs by "
                        + Durations.format(d.drift().abs()) + (d.drift().isNegative() ? " (late)" : " (early)")
                        + (d.zoneAssumed() ? ", the zone of this computer assumed" : "")));
            }
        } catch (CliException e) {
            context.trace("device " + dev.instance() + ": no drift check: " + e.getMessage());
        }
    }

    private void write(OutputFormat format, Map<Integer, Measure> measures, List<Finding> findings) {
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            List<Object> list = new ArrayList<>();
            for (Measure m : measures.values()) {
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("device", m.device);
                dm.put("address", m.address);
                dm.put("responseMs", m.responseMs);
                dm.put("driftMs", m.driftMs);
                dm.put("segmentation", m.segmentation);
                dm.put("maxApdu", m.maxApdu);
                dm.put("objects", m.objects);
                dm.put("error", m.error);
                list.add(dm);
            }
            doc.put("devices", list);
            doc.put("findings", findings.stream().map(f -> {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("device", f.device() < 0 ? null : f.device());
                fm.put("check", f.check());
                fm.put("detail", f.detail());
                return (Object) fm;
            }).toList());
            context.println(Json.write(doc, true));
            return;
        }
        Table t = new Table("DEVICE", "RESPONSE", "DRIFT", "SEGMENTATION", "MAX-APDU", "OBJECTS");
        for (Measure m : measures.values()) {
            t.row(m.device, m.responseMs == null ? "-" : m.responseMs + " ms",
                    m.driftMs == null ? "-" : m.driftMs + " ms", m.segmentation == null ? "-" : m.segmentation,
                    m.maxApdu == null ? "-" : m.maxApdu, m.objects == null ? "-" : m.objects);
        }
        context.print(t.render());
        if (findings.isEmpty()) {
            context.println("no finding");
        }
        for (Finding f : findings) {
            context.println((f.device() < 0 ? "network" : "device " + f.device()) + ": " + f.check() + ": "
                    + f.detail());
        }
    }
}
