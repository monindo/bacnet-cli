package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.BuildInfo;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.type.Datatype;
import java.net.Inet6Address;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code bacnet probe}: the read-only checks of one device, as a report to attach to an issue. It sends no change and
 * no subscription; each check has a bound on its requests.
 */
@Command(name = "probe", description = "Run read-only checks on one device and make a report to attach to an issue: "
        + "discovery, identity, capabilities, arrays, error answers, ReadPropertyMultiple, the objects, segmentation, "
        + "events, trend logs and time. Sends no change and no subscription. The report holds no object name, value "
        + "or address unless --include-values is given; it holds the vendor, model and firmware of the device.")
public final class ProbeCommand extends BaseCommand {

    /** The schema of the report. */
    public static final String SCHEMA = "bacnet-probe/1";
    /** The default of {@code --max-objects}. */
    static final int MAX_OBJECTS = 200;
    /** The largest {@code --max-objects}. */
    static final int MAX_MAX_OBJECTS = 5000;
    /** The most findings that a check keeps. */
    static final int MAX_FINDINGS = 32;
    /** The most object types that the checks of each type cover. */
    static final int MAX_TYPES = 24;
    /** The most trend logs read. */
    static final int MAX_TREND_LOGS = 3;
    /** The longest text of the identity of the device, in characters. */
    static final int MAX_TEXT = 64;
    /** How long the probe waits for the anomaly reports that the libraries build after the checks. */
    static final Duration REPORT_WAIT = Duration.ofSeconds(2);
    /** The large property identifiers that a device must refuse cleanly or answer. */
    static final List<Long> LARGE_IDS = List.of(255L, 256L, 512L, 4096L, 70000L);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<ObjectType> POINT_TYPES = Set.of(ObjectType.ANALOG_INPUT, ObjectType.ANALOG_OUTPUT,
            ObjectType.ANALOG_VALUE, ObjectType.BINARY_INPUT, ObjectType.BINARY_OUTPUT, ObjectType.BINARY_VALUE,
            ObjectType.MULTI_STATE_INPUT, ObjectType.MULTI_STATE_OUTPUT, ObjectType.MULTI_STATE_VALUE);
    private static final List<PropertyIdentifier> IDENTITY = List.of(PropertyIdentifier.OBJECT_IDENTIFIER,
            PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.OBJECT_TYPE, PropertyIdentifier.SYSTEM_STATUS,
            PropertyIdentifier.VENDOR_NAME, PropertyIdentifier.VENDOR_IDENTIFIER, PropertyIdentifier.MODEL_NAME,
            PropertyIdentifier.FIRMWARE_REVISION, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION,
            PropertyIdentifier.PROTOCOL_VERSION, PropertyIdentifier.PROTOCOL_REVISION,
            PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED, PropertyIdentifier.SEGMENTATION_SUPPORTED,
            PropertyIdentifier.APDU_TIMEOUT, PropertyIdentifier.NUMBER_OF_APDU_RETRIES,
            PropertyIdentifier.DATABASE_REVISION);
    private static final Set<PropertyIdentifier> NOT_IN_PROPERTY_LIST = Set.of(PropertyIdentifier.OBJECT_IDENTIFIER,
            PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.OBJECT_TYPE, PropertyIdentifier.PROPERTY_LIST);

    @Parameters(index = "0", paramLabel = "DEVICE", description = "The device: its instance, or its name in the "
            + "site profile.")
    private String device;

    @Option(names = "--include-values", description = "Put object names, values and the address of the device in "
            + "the report. Without it, the report holds the type of each value only.")
    private boolean includeValues;

    @Option(names = "--max-objects", paramLabel = "N", description = "Check at most N analog, binary and "
            + "multi-state objects, 1 to 5000. Default: 200.")
    private Integer maxObjects;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to wait for the I-Am of the device, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--file", paramLabel = "FILE", description = "Also write the report to this file.")
    private Path file;

    @Option(names = "--force", description = "Replace the file if it exists.")
    private boolean force;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ProbeCommand(Context context) {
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
     * One item that a check found wrong.
     *
     * @param where the object and property, such as {@code analog-input,3 present-value}
     * @param problem what is wrong, without names or values unless they are allowed
     * @param actual the normalised outcome of the request
     */
    record Finding(String where, String problem, Map<String, Object> actual) {
    }

    /**
     * The outcome of one check.
     *
     * @param name the name of the check
     * @param outcome {@code pass}, {@code fail}, {@code not-applicable} or {@code no-answer}
     * @param expected what the standard asks for, in a few words
     * @param reason why the check is not applicable, or a note; empty if none
     * @param requests the number of requests sent
     * @param findings what is wrong, at most {@value #MAX_FINDINGS}
     * @param more the number of findings that were not kept
     * @param facts what the check measured, without names or values unless they are allowed
     */
    record Check(String name, String outcome, String expected, String reason, int requests, List<Finding> findings,
            int more, Map<String, Object> facts) {
    }

    /** The state of one probe. */
    private final class Probe {
        final DeviceIdentifier dev;
        final ObjectIdentifier deviceObject;
        final Session session;
        final Map<String, Object> peer = new LinkedHashMap<>();
        Optional<DiscoveredDevice> found = Optional.empty();
        Optional<BACnetValue> services = Optional.empty();
        Optional<BACnetValue> name = Optional.empty();
        List<ObjectIdentifier> objects = List.of();
        boolean answered;
        int requests;
        List<Finding> findings = new ArrayList<>();
        int more;

        Probe(DeviceIdentifier dev) {
            this.dev = dev;
            this.deviceObject = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
            this.session = context.session();
        }

        void find(String where, String problem, Map<String, Object> actual) {
            if (findings.size() < MAX_FINDINGS) {
                findings.add(new Finding(where, problem, actual));
            } else {
                more++;
            }
        }

        Check end(String name, String expected, Map<String, Object> facts, int sent) {
            String outcome = findings.isEmpty() ? "pass" : "fail";
            Check c = new Check(name, outcome, expected, "", sent, List.copyOf(findings), more, facts);
            findings = new ArrayList<>();
            more = 0;
            return c;
        }

        Check notApplicable(String name, String expected, String reason) {
            findings = new ArrayList<>();
            more = 0;
            return new Check(name, "not-applicable", expected, reason, 0, List.of(), 0, Map.of());
        }

        /** One ReadProperty: the value, or the failure. */
        Result read(ObjectIdentifier o, PropertyReference ref) throws InterruptedException {
            requests++;
            try {
                BACnetValue v = session.await(session.client().readProperty(dev, o, ref));
                answered = true;
                return new Result(Optional.of(v), Optional.empty());
            } catch (BACnetException e) {
                if (!(e instanceof BACnetTimeoutException) && !(e instanceof BACnetDeviceNotFoundException)) {
                    answered = true;
                }
                return new Result(Optional.empty(), Optional.of(e));
            }
        }

        boolean executes(String service) {
            return Capabilities.executes(services, service).orElse(false);
        }
    }

    /** The answer of one request: a value or a failure. */
    private record Result(Optional<BACnetValue> value, Optional<BACnetException> failure) {
        boolean ok() {
            return value.isPresent();
        }

        boolean error(ErrorClass c, ErrorCode... codes) {
            if (failure.isPresent() && failure.get() instanceof BACnetErrorException e
                    && e.error().errorClass().equals(c)) {
                for (ErrorCode code : codes) {
                    if (e.error().errorCode().equals(code)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("probe", OUTPUTS);
        int max = maxObjects == null ? MAX_OBJECTS : maxObjects;
        if (max < 1 || max > MAX_MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max-objects: must be 1 to " + MAX_MAX_OBJECTS);
        }
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        if (force && file == null) {
            throw new CliException(ExitCode.USAGE, "--force goes with --file");
        }
        Path out = file == null ? null : context.host().directory().resolve(file);
        Session session = context.session();
        session.reportAnomalies();
        List<Check> checks = new ArrayList<>();
        Probe p;
        List<Json.Raw> anomalies;
        try (AnomalyCapture capture = new AnomalyCapture(context.options().anomalyReports())) {
            p = new Probe(new Devices(context).resolve(device, false, Optional.empty()).device());
            context.note("probe of device " + p.dev.instance() + ": read-only checks");
            checks.add(discovery(p, window));
            checks.add(identity(p));
            if (!p.answered) {
                throw new CliException(ExitCode.NO_ANSWER, "device " + p.dev.instance() + " does not answer: no "
                        + "check was made");
            }
            checks.add(capabilities(p));
            checks.add(wildcard(p));
            checks.add(objectList(p));
            checks.add(arrayBounds(p));
            checks.add(unknownObject(p));
            checks.add(unknownProperty(p));
            checks.add(largeIds(p));
            checks.add(rpm(p));
            checks.add(propertyList(p));
            checks.add(objectProperties(p, max));
            checks.add(segmentation(p));
            checks.add(events(p));
            checks.add(trendLogs(p));
            checks.add(time(p));
            anomalies = capture.await(session.reportIds(), session.reportIds().isEmpty() ? Duration.ZERO
                    : REPORT_WAIT);
        }
        Map<String, Object> report = report(p, checks, anomalies, max);
        String json = Json.write(report, true);
        if (out != null) {
            FileTransfer.writeLocal(out, (json + "\n").getBytes(StandardCharsets.UTF_8), force);
            context.note("wrote " + out);
        }
        if (format == OutputFormat.JSON) {
            context.println(json);
        } else {
            table(checks, anomalies.size());
        }
        context.note("report " + report.get("id") + ": read it, then attach it to an issue of "
                + "https://github.com/monindo/bacnet-java-client/issues/new?template=protocol-anomaly.yml");
        return ExitCode.SUCCESS.code();
    }

    // ---- the checks ---------------------------------------------------------------------------------------------

    private Check discovery(Probe p, Duration window) throws InterruptedException {
        String expected = "one I-Am to a Who-Is for this instance, with max APDU, segmentation and vendor";
        p.requests = 1;
        List<DiscoveredDevice> answers;
        try {
            answers = p.session.await(p.session.client().discover(p.dev.instance(), p.dev.instance(), window),
                    window);
        } catch (BACnetException e) {
            p.find("who-is", "the Who-Is failed", outcome(e));
            return p.end("discovery", expected, Map.of(), 1);
        }
        List<DiscoveredDevice> mine = answers.stream().filter(d -> d.device().equals(p.dev)).toList();
        if (mine.isEmpty()) {
            return new Check("discovery", "no-answer", expected, "", 1, List.of(), 0, Map.of());
        }
        p.answered = true;
        DiscoveredDevice d = mine.get(0);
        p.found = Optional.of(d);
        p.peer.put("deviceInstance", p.dev.instance());
        p.peer.put("vendorId", d.vendorId());
        p.peer.put("maxApduAccepted", d.maxApduLength());
        if (d.segmentation() != Segmentation.UNKNOWN) {
            p.peer.put("segmentation", Ascii.lower(d.segmentation().name()));
        } else {
            p.find("i-am", "the segmentation of the I-Am is not 0 to 3", Map.of("kind", "ok"));
        }
        if (includeValues && d.address() != null) {
            p.peer.put("address", Text.oneLine(d.address().toString()));
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("answers", mine.size());
        facts.put("maxApdu", d.maxApduLength());
        facts.put("segmentation", Ascii.lower(d.segmentation().name()));
        facts.put("vendorId", d.vendorId());
        if (mine.size() > 1) {
            p.find("i-am", mine.size() + " answers from different addresses for one instance", Map.of("kind",
                    "ok"));
        }
        if (d.maxApduLength() < 50) {
            p.find("i-am", "max APDU " + d.maxApduLength() + " is less than 50", Map.of("kind", "ok"));
        }
        return p.end("discovery", expected, facts, 1);
    }

    private Check identity(Probe p) throws InterruptedException {
        String expected = "each identity property of the Device object, with its datatype";
        int start = p.requests;
        Map<PropertyIdentifier, BACnetValue> values = new HashMap<>();
        boolean timeouts = true;
        for (PropertyIdentifier prop : IDENTITY) {
            Result r = p.read(p.deviceObject, PropertyReference.of(prop));
            if (r.ok()) {
                timeouts = false;
                values.put(prop, r.value().get());
                datatype(p, p.deviceObject, PropertyReference.of(prop), r.value().get());
            } else {
                BACnetException e = r.failure().orElseThrow();
                if (!(e instanceof BACnetTimeoutException || e instanceof BACnetDeviceNotFoundException)) {
                    timeouts = false;
                }
                p.find(where(p.deviceObject, prop), "not read", outcome(e));
            }
            if (timeouts && prop.equals(PropertyIdentifier.OBJECT_NAME)) {
                return new Check("device-identity", "no-answer", expected, "", p.requests - start, List.of(), 0,
                        Map.of());
            }
        }
        p.name = Optional.ofNullable(values.get(PropertyIdentifier.OBJECT_NAME));
        BACnetValue id = values.get(PropertyIdentifier.OBJECT_IDENTIFIER);
        if (id != null && !(id instanceof BACnetValue.ObjectId o && o.value().equals(p.deviceObject))) {
            p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_IDENTIFIER), "is not the Device object of the "
                    + "instance", ok(id));
        }
        BACnetValue version = values.get(PropertyIdentifier.PROTOCOL_VERSION);
        if (version instanceof BACnetValue.Unsigned u && u.value() != 1) {
            p.find(where(p.deviceObject, PropertyIdentifier.PROTOCOL_VERSION), "is not 1", ok(version));
        }
        number(values, PropertyIdentifier.PROTOCOL_REVISION).ifPresent(n -> p.peer.put("protocolRevision", n));
        if (p.found.isPresent()) {
            number(values, PropertyIdentifier.VENDOR_IDENTIFIER).filter(n -> n != p.found.get().vendorId())
                    .ifPresent(n -> p.find(where(p.deviceObject, PropertyIdentifier.VENDOR_IDENTIFIER),
                            "differs from the vendor of the I-Am",
                            ok(values.get(PropertyIdentifier.VENDOR_IDENTIFIER))));
            number(values, PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED).filter(n -> n != p.found.get()
                    .maxApduLength()).ifPresent(n -> p.find(where(p.deviceObject,
                            PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED), "differs from the max APDU of the I-Am",
                            ok(values.get(PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED))));
        } else {
            number(values, PropertyIdentifier.VENDOR_IDENTIFIER).ifPresent(n -> p.peer.put("vendorId", n));
            p.peer.put("deviceInstance", p.dev.instance());
        }
        text(values, PropertyIdentifier.VENDOR_NAME).ifPresent(t -> p.peer.put("vendorName", t));
        text(values, PropertyIdentifier.MODEL_NAME).ifPresent(t -> p.peer.put("modelName", t));
        text(values, PropertyIdentifier.FIRMWARE_REVISION).ifPresent(t -> p.peer.put("firmwareRevision", t));
        text(values, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION)
                .ifPresent(t -> p.peer.put("applicationSoftwareVersion", t));
        return p.end("device-identity", expected, Map.of("properties", IDENTITY.size()), p.requests - start);
    }

    private Check capabilities(Probe p) throws InterruptedException {
        String expected = "Protocol_Services_Supported and Protocol_Object_Types_Supported are bit strings";
        int start = p.requests;
        Map<String, Object> facts = new LinkedHashMap<>();
        for (PropertyIdentifier prop : List.of(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED)) {
            Result r = p.read(p.deviceObject, PropertyReference.of(prop));
            if (r.ok() && r.value().get() instanceof BACnetValue.BitString b) {
                facts.put(prop.name(), bits(b));
                if (prop.equals(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED)) {
                    p.services = r.value();
                }
            } else if (r.ok()) {
                p.find(where(p.deviceObject, prop), "is not a bit string", ok(r.value().get()));
            } else {
                p.find(where(p.deviceObject, prop), "not read", outcome(r.failure().get()));
            }
        }
        return p.end("capabilities", expected, facts, p.requests - start);
    }

    private Check wildcard(Probe p) throws InterruptedException {
        String expected = "Object_Name of device,4194303 is the Object_Name of the device";
        int start = p.requests;
        ObjectIdentifier any = ObjectIdentifier.of(ObjectType.DEVICE, 4194303);
        Result r = p.read(any, PropertyReference.of(PropertyIdentifier.OBJECT_NAME));
        if (!r.ok()) {
            p.find(where(any, PropertyIdentifier.OBJECT_NAME), "not read", outcome(r.failure().get()));
        } else if (p.name.isPresent() && !p.name.get().equals(r.value().get())) {
            p.find(where(any, PropertyIdentifier.OBJECT_NAME), "differs from the Object_Name of the device",
                    ok(r.value().get()));
        }
        return p.end("wildcard-instance", expected, Map.of(), p.requests - start);
    }

    private Check objectList(Probe p) throws InterruptedException {
        String expected = "Object_List[0] is the size, then the elements; the Device object is in the list";
        int start = p.requests;
        PropertyReference size = PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0);
        Result r0 = p.read(p.deviceObject, size);
        long n = -1;
        if (r0.ok() && r0.value().get() instanceof BACnetValue.Unsigned u) {
            n = u.value();
        } else if (r0.ok()) {
            p.find(Values.object(p.deviceObject) + " object-list[0]", "is not an unsigned number", ok(r0.value().get()));
        } else {
            p.find(Values.object(p.deviceObject) + " object-list[0]", "not read", outcome(r0.failure().get()));
        }
        if (n >= 1) {
            Result r1 = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 1));
            if (!r1.ok()) {
                p.find(Values.object(p.deviceObject) + " object-list[1]", "not read", outcome(r1.failure().get()));
            } else if (!(r1.value().get() instanceof BACnetValue.ObjectId)) {
                p.find(Values.object(p.deviceObject) + " object-list[1]", "is not an object identifier", ok(r1.value().get()));
            }
        }
        p.requests++;
        try {
            p.objects = p.session.await(p.session.client().readObjectList(p.dev));
        } catch (BACnetException e) {
            p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "not read", outcome(e));
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("size", n);
        facts.put("read", p.objects.size());
        if (!p.objects.isEmpty()) {
            if (n >= 0 && n != p.objects.size()) {
                p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "has " + p.objects.size() + " elements, and object-list[0] is " + n,
                        Map.of("kind", "ok"));
            }
            if (!p.objects.contains(p.deviceObject)) {
                p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "does not hold the Device object", Map.of("kind", "ok"));
            }
            if (new HashSet<>(p.objects).size() != p.objects.size()) {
                p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "holds an object twice", Map.of("kind", "ok"));
            }
            Map<String, Integer> types = new TreeMap<>();
            p.objects.forEach(o -> types.merge(o.type().name(), 1, Integer::sum));
            facts.put("types", types);
        }
        return p.end("object-list", expected, facts, p.requests - start);
    }

    private Check arrayBounds(Probe p) throws InterruptedException {
        String expected = "object-list past its end gives property/invalid-array-index; an index on object-name "
                + "gives an error";
        int start = p.requests;
        if (p.objects.isEmpty()) {
            return p.notApplicable("array-bounds", expected, "the Object_List was not read");
        }
        Result past = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST,
                p.objects.size() + 1L));
        if (!past.error(ErrorClass.PROPERTY, ErrorCode.INVALID_ARRAY_INDEX)) {
            p.find(Values.object(p.deviceObject) + " object-list[" + (p.objects.size() + 1) + "]", "expected property/invalid-array-index",
                    result(past));
        }
        Result scalar = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_NAME, 1));
        if (!scalar.error(ErrorClass.PROPERTY, ErrorCode.PROPERTY_IS_NOT_AN_ARRAY, ErrorCode.INVALID_ARRAY_INDEX)) {
            p.find(Values.object(p.deviceObject) + " object-name[1]", "expected property/property-is-not-an-array or invalid-array-index",
                    result(scalar));
        }
        return p.end("array-bounds", expected, Map.of(), p.requests - start);
    }

    private Check unknownObject(Probe p) throws InterruptedException {
        String expected = "an object that is not in the Object_List gives object/unknown-object";
        int start = p.requests;
        ObjectType type = p.objects.stream().map(ObjectIdentifier::type).filter(t -> !t.equals(ObjectType.DEVICE))
                .findFirst().orElse(ObjectType.DEVICE);
        Set<Integer> used = new HashSet<>();
        p.objects.stream().filter(o -> o.type().equals(type)).forEach(o -> used.add(o.instance()));
        used.add(p.dev.instance());
        int instance = 4194302;
        while (used.contains(instance)) {
            instance--;
        }
        ObjectIdentifier missing = ObjectIdentifier.of(type, instance);
        Result r = p.read(missing, PropertyReference.of(PropertyIdentifier.OBJECT_NAME));
        if (!r.error(ErrorClass.OBJECT, ErrorCode.UNKNOWN_OBJECT)) {
            p.find(where(missing, PropertyIdentifier.OBJECT_NAME), "expected object/unknown-object", result(r));
        }
        return p.end("unknown-object", expected, Map.of(), p.requests - start);
    }

    private Check unknownProperty(Probe p) throws InterruptedException {
        String expected = "present-value of the Device object gives property/unknown-property";
        int start = p.requests;
        Result r = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE));
        if (!r.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
            p.find(where(p.deviceObject, PropertyIdentifier.PRESENT_VALUE), "expected property/unknown-property",
                    result(r));
        }
        return p.end("unknown-property", expected, Map.of(), p.requests - start);
    }

    private Check largeIds(Probe p) throws InterruptedException {
        String expected = "property identifiers 255, 256, 512, 4096 and 70000 give a value or "
                + "property/unknown-property, never a Reject";
        int start = p.requests;
        for (long id : LARGE_IDS) {
            PropertyIdentifier prop = PropertyIdentifier.of(id);
            Result r = p.read(p.deviceObject, PropertyReference.of(prop));
            if (!r.ok() && !r.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
                p.find(Values.object(p.deviceObject) + " property " + id, "expected a value or property/unknown-property", result(r));
            }
        }
        return p.end("large-property-identifiers", expected, Map.of(), p.requests - start);
    }

    private Check rpm(Probe p) throws InterruptedException {
        String expected = "results in the order of the request, errors inline, and ALL, REQUIRED and OPTIONAL "
                + "expanded";
        if (!p.executes("read-property-multiple")) {
            return p.notApplicable("read-property-multiple", expected,
                    "Protocol_Services_Supported has no ReadPropertyMultiple");
        }
        int start = p.requests;
        PropertyReference name = PropertyReference.of(PropertyIdentifier.OBJECT_NAME);
        rpmOrder(p, "two properties of one object", List.of(new ReadAccessSpecification(p.deviceObject,
                List.of(name, PropertyReference.of(PropertyIdentifier.VENDOR_IDENTIFIER)))), false);
        List<ObjectIdentifier> three = new ArrayList<>();
        three.add(p.deviceObject);
        p.objects.stream().filter(o -> !o.equals(p.deviceObject)).limit(2).forEach(three::add);
        rpmOrder(p, three.size() + " objects", three.stream().map(o -> new ReadAccessSpecification(o, List.of(name)))
                .toList(), false);
        rpmOrder(p, "one good and one unknown property", List.of(new ReadAccessSpecification(p.deviceObject,
                List.of(name, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE)))), true);
        int types = 0;
        for (ObjectIdentifier o : firstOfEachType(p)) {
            types++;
            for (PropertyIdentifier special : List.of(PropertyIdentifier.ALL, PropertyIdentifier.REQUIRED,
                    PropertyIdentifier.OPTIONAL)) {
                p.requests++;
                try {
                    List<PropertyResult> r = p.session.await(p.session.client().readPropertyMultiple(p.dev, List.of(
                            new ReadAccessSpecification(o, List.of(PropertyReference.of(special))))));
                    if (r.isEmpty() && !special.equals(PropertyIdentifier.OPTIONAL)) {
                        p.find(Values.object(o) + " " + special.name(), "gives no property", Map.of("kind", "ok"));
                    }
                    if (r.stream().anyMatch(x -> !x.object().equals(o))) {
                        p.find(Values.object(o) + " " + special.name(), "gives a result of another object",
                                Map.of("kind", "ok"));
                    }
                } catch (BACnetException e) {
                    p.find(Values.object(o) + " " + special.name(), "failed", outcome(e));
                }
            }
        }
        return p.end("read-property-multiple", expected, Map.of("types", types), p.requests - start);
    }

    private void rpmOrder(Probe p, String what, List<ReadAccessSpecification> specs, boolean lastFails)
            throws InterruptedException {
        p.requests++;
        try {
            List<PropertyResult> r = p.session.await(p.session.client().readPropertyMultiple(p.dev, specs));
            List<String> asked = new ArrayList<>();
            specs.forEach(s -> s.properties().forEach(ref -> asked.add(Values.object(s.object()) + " "
                    + ref.property().name())));
            List<String> got = r.stream().map(x -> Values.object(x.object()) + " " + x.reference().property().name())
                    .toList();
            if (!asked.equals(got)) {
                p.find(what, "the results are not in the order of the request", Map.of("kind", "ok"));
                return;
            }
            for (int i = 0; i < r.size(); i++) {
                boolean last = i == r.size() - 1;
                PropertyResult x = r.get(i);
                if (lastFails && last) {
                    if (x.error().filter(e -> e.errorClass().equals(ErrorClass.PROPERTY)
                            && e.errorCode().equals(ErrorCode.UNKNOWN_PROPERTY)).isEmpty()) {
                        p.find(what + ": " + got.get(i), "expected property/unknown-property inline", result(x));
                    }
                } else if (x.value().isEmpty()) {
                    p.find(what + ": " + got.get(i), "expected a value", result(x));
                }
            }
        } catch (BACnetException e) {
            p.find(what, "failed", outcome(e));
        }
    }

    private Check propertyList(Probe p) throws InterruptedException {
        String expected = "Property_List of each type has the properties of ALL, without Object_Identifier, "
                + "Object_Name, Object_Type and Property_List";
        if (!p.executes("read-property-multiple")) {
            return p.notApplicable("property-list", expected, "Protocol_Services_Supported has no "
                    + "ReadPropertyMultiple, so ALL cannot be read");
        }
        int start = p.requests;
        Result first = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.PROPERTY_LIST));
        if (first.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
            return new Check("property-list", "not-applicable", expected, "the Device object has no Property_List",
                    p.requests - start, List.of(), 0, Map.of());
        }
        int types = 0;
        for (ObjectIdentifier o : firstOfEachType(p)) {
            types++;
            Result list = o.equals(p.deviceObject) ? first
                    : p.read(o, PropertyReference.of(PropertyIdentifier.PROPERTY_LIST));
            if (!list.ok()) {
                p.find(where(o, PropertyIdentifier.PROPERTY_LIST), "not read", result(list));
                continue;
            }
            // A list of one property comes as that property alone: it is still a list.
            List<BACnetValue> items = Values.elements(list.value().get());
            if (!items.stream().allMatch(v -> v instanceof BACnetValue.Enumerated)) {
                p.find(where(o, PropertyIdentifier.PROPERTY_LIST), "is not a list of property identifiers",
                        ok(list.value().get()));
                continue;
            }
            Set<Long> listed = new HashSet<>();
            for (BACnetValue v : items) {
                listed.add(((BACnetValue.Enumerated) v).value());
            }
            for (PropertyIdentifier no : NOT_IN_PROPERTY_LIST) {
                if (listed.contains(no.value())) {
                    p.find(where(o, PropertyIdentifier.PROPERTY_LIST), "holds " + no.name(), Map.of("kind", "ok"));
                }
            }
            p.requests++;
            try {
                List<PropertyResult> all = p.session.await(p.session.client().readPropertyMultiple(p.dev, List.of(
                        new ReadAccessSpecification(o, List.of(PropertyReference.of(PropertyIdentifier.ALL))))));
                for (PropertyResult r : all) {
                    PropertyIdentifier prop = r.reference().property();
                    if (!NOT_IN_PROPERTY_LIST.contains(prop) && !listed.contains(prop.value())) {
                        p.find(where(o, PropertyIdentifier.PROPERTY_LIST), "does not hold " + prop.name()
                                + ", that ALL gives", Map.of("kind", "ok"));
                    }
                }
            } catch (BACnetException e) {
                p.find(Values.object(o) + " all", "failed", outcome(e));
            }
        }
        return p.end("property-list", expected, Map.of("types", types), p.requests - start);
    }

    private Check objectProperties(Probe p, int max) throws InterruptedException {
        String expected = "unique names; Status_Flags of 4 bits; a REAL for analog, 0 or 1 for binary, 1 to "
                + "Number_Of_States for multi-state";
        List<ObjectIdentifier> points = p.objects.stream().filter(o -> POINT_TYPES.contains(o.type())).toList();
        if (points.isEmpty()) {
            return p.notApplicable("object-properties", expected, "the device has no analog, binary or multi-state "
                    + "object");
        }
        int start = p.requests;
        List<ObjectIdentifier> checked = points.subList(0, Math.min(max, points.size()));
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        for (ObjectIdentifier o : checked) {
            refs.add(Reads.ref(o, PropertyIdentifier.OBJECT_NAME));
            refs.add(Reads.ref(o, PropertyIdentifier.STATUS_FLAGS));
            refs.add(Reads.ref(o, PropertyIdentifier.PRESENT_VALUE));
            if (Values.analog(o.type())) {
                refs.add(Reads.ref(o, PropertyIdentifier.UNITS));
            } else if (Values.multiState(o.type())) {
                refs.add(Reads.ref(o, PropertyIdentifier.NUMBER_OF_STATES));
            }
        }
        List<PropertyResult> results;
        try {
            p.requests += Math.max(1, refs.size() / 20);
            results = Reads.batch(context, p.dev, refs);
        } catch (BACnetException e) {
            p.find("objects", "not read", outcome(e));
            return p.end("object-properties", expected, Map.of(), p.requests - start);
        }
        Map<BACnetValue, ObjectIdentifier> names = new HashMap<>();
        names.put(p.name.orElse(BACnetValue.Null.INSTANCE), p.deviceObject);
        Map<ObjectIdentifier, Map<PropertyIdentifier, PropertyResult>> by = new LinkedHashMap<>();
        for (PropertyResult r : results) {
            by.computeIfAbsent(r.object(), k -> new HashMap<>()).put(r.reference().property(), r);
        }
        for (ObjectIdentifier o : checked) {
            Map<PropertyIdentifier, PropertyResult> m = by.getOrDefault(o, Map.of());
            PropertyResult name = m.get(PropertyIdentifier.OBJECT_NAME);
            if (name != null && name.value().isPresent()) {
                ObjectIdentifier other = names.putIfAbsent(name.value().get(), o);
                if (other != null) {
                    p.find(where(o, PropertyIdentifier.OBJECT_NAME), "is the name of " + Values.object(other) + " too",
                            Map.of("kind", "ok"));
                }
            } else {
                p.find(where(o, PropertyIdentifier.OBJECT_NAME), "not read", result(name));
            }
            PropertyResult flags = m.get(PropertyIdentifier.STATUS_FLAGS);
            if (flags == null || flags.value().isEmpty()) {
                p.find(where(o, PropertyIdentifier.STATUS_FLAGS), "not read", result(flags));
            } else if (!(flags.value().get() instanceof BACnetValue.BitString b && b.length() == 4)) {
                p.find(where(o, PropertyIdentifier.STATUS_FLAGS), "is not a bit string of 4 bits",
                        ok(flags.value().get()));
            }
            PropertyResult pv = m.get(PropertyIdentifier.PRESENT_VALUE);
            if (pv == null || pv.value().isEmpty()) {
                p.find(where(o, PropertyIdentifier.PRESENT_VALUE), "not read", result(pv));
                continue;
            }
            BACnetValue v = pv.value().get();
            if (Values.analog(o.type())) {
                if (!(v instanceof BACnetValue.Real)) {
                    p.find(where(o, PropertyIdentifier.PRESENT_VALUE), "is not a REAL", ok(v));
                }
                PropertyResult units = m.get(PropertyIdentifier.UNITS);
                if (units == null || units.value().isEmpty()
                        || !(units.value().get() instanceof BACnetValue.Enumerated)) {
                    p.find(where(o, PropertyIdentifier.UNITS), "is not an enumerated value", result(units));
                }
            } else if (Values.binary(o.type())) {
                if (!(v instanceof BACnetValue.Enumerated e && (e.value() == 0 || e.value() == 1))) {
                    p.find(where(o, PropertyIdentifier.PRESENT_VALUE), "is not inactive or active", ok(v));
                }
            } else {
                PropertyResult states = m.get(PropertyIdentifier.NUMBER_OF_STATES);
                long n = states != null && states.value().isPresent()
                        && states.value().get() instanceof BACnetValue.Unsigned u ? u.value() : -1;
                if (n < 1) {
                    p.find(where(o, PropertyIdentifier.NUMBER_OF_STATES), "is not an unsigned number of 1 or more",
                            result(states));
                } else if (!(v instanceof BACnetValue.Unsigned u && u.value() >= 1 && u.value() <= n)) {
                    p.find(where(o, PropertyIdentifier.PRESENT_VALUE), "is not 1 to Number_Of_States", ok(v));
                }
            }
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("checked", checked.size());
        facts.put("points", points.size());
        return p.end("object-properties", expected, facts, p.requests - start);
    }

    private Check segmentation(Probe p) throws InterruptedException {
        String expected = "the whole Object_List in one answer, segmented when it does not fit";
        int start = p.requests;
        Result r = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST));
        Segmentation seg = p.found.map(DiscoveredDevice::segmentation).orElse(Segmentation.UNKNOWN);
        boolean sends = seg == Segmentation.BOTH || seg == Segmentation.TRANSMIT;
        String reason = "";
        if (r.ok()) {
            // An Object_List of one object (the Device object alone) comes as that identifier: it is still a list.
            if (!Values.elements(r.value().get()).stream().allMatch(v -> v instanceof BACnetValue.ObjectId)) {
                p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "is not a list of object identifiers",
                        ok(r.value().get()));
            }
        } else if (!sends && r.failure().get() instanceof BACnetAbortException a
                && a.reason().name().equals("segmentation-not-supported")) {
            reason = "the device does not send segments, and the list does not fit in one answer";
        } else {
            p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "not read whole", result(r));
        }
        Check c = p.end("segmentation", expected, Map.of("segmentation", Ascii.lower(seg.name())),
                p.requests - start);
        return reason.isEmpty() ? c : new Check(c.name(), c.outcome(), c.expected(), reason, c.requests(),
                c.findings(), c.more(), c.facts());
    }

    private Check events(Probe p) throws InterruptedException {
        String expected = "GetEventInformation, or GetAlarmSummary, gives a list";
        int start = p.requests;
        if (p.executes("get-event-information")) {
            p.requests++;
            try {
                int n = p.session.await(p.session.client().getEventInformation(p.dev)).summaries().size();
                return p.end("events", expected, Map.of("service", "get-event-information", "events", n),
                        p.requests - start);
            } catch (BACnetException e) {
                p.find("get-event-information", "failed", outcome(e));
                return p.end("events", expected, Map.of(), p.requests - start);
            }
        }
        if (p.executes("get-alarm-summary")) {
            p.requests++;
            try {
                int n = p.session.await(p.session.client().getAlarmSummary(p.dev)).size();
                return p.end("events", expected, Map.of("service", "get-alarm-summary", "events", n),
                        p.requests - start);
            } catch (BACnetException e) {
                p.find("get-alarm-summary", "failed", outcome(e));
                return p.end("events", expected, Map.of(), p.requests - start);
            }
        }
        return p.notApplicable("events", expected, "Protocol_Services_Supported has neither GetEventInformation nor "
                + "GetAlarmSummary");
    }

    private Check trendLogs(Probe p) throws InterruptedException {
        String expected = "ReadRange by position gives records and result flags";
        List<ObjectIdentifier> logs = p.objects.stream().filter(o -> o.type().equals(ObjectType.TREND_LOG))
                .limit(MAX_TREND_LOGS).toList();
        if (logs.isEmpty()) {
            return p.notApplicable("trend-logs", expected, "the device has no Trend Log object");
        }
        if (!p.executes("read-range")) {
            return p.notApplicable("trend-logs", expected, "Protocol_Services_Supported has no ReadRange");
        }
        int start = p.requests;
        for (ObjectIdentifier o : logs) {
            p.requests++;
            try {
                p.session.await(p.session.client().readRange(p.dev, o, PropertyReference.of(
                        PropertyIdentifier.LOG_BUFFER), new RangeSpec.ByPosition(1, 10)));
            } catch (BACnetException e) {
                p.find(where(o, PropertyIdentifier.LOG_BUFFER), "ReadRange failed", outcome(e));
            }
        }
        return p.end("trend-logs", expected, Map.of("logs", logs.size()), p.requests - start);
    }

    private Check time(Probe p) throws InterruptedException {
        String expected = "Local_Date and Local_Time, with the drift from this computer";
        int start = p.requests;
        p.requests += 2;
        try {
            TimeSyncCommand.Drift d = TimeSyncCommand.drift(context, p.dev, false);
            Map<String, Object> facts = new LinkedHashMap<>();
            facts.put("driftMs", d.drift().toMillis());
            facts.put("uncertaintyMs", d.uncertainty().toMillis());
            return p.end("time", expected, facts, p.requests - start);
        } catch (CliException e) {
            return new Check("time", "not-applicable", expected, "the device gives no Local_Date and Local_Time",
                    p.requests - start, List.of(), 0, Map.of());
        } catch (BACnetException e) {
            p.find(where(p.deviceObject, PropertyIdentifier.LOCAL_DATE), "not read", outcome(e));
            return p.end("time", expected, Map.of(), p.requests - start);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private List<ObjectIdentifier> firstOfEachType(Probe p) {
        Map<ObjectType, ObjectIdentifier> first = new LinkedHashMap<>();
        first.put(ObjectType.DEVICE, p.deviceObject);
        for (ObjectIdentifier o : p.objects) {
            if (first.size() >= MAX_TYPES) {
                break;
            }
            first.putIfAbsent(o.type(), o);
        }
        return List.copyOf(first.values());
    }

    private void datatype(Probe p, ObjectIdentifier o, PropertyReference ref, BACnetValue v) {
        Optional<Datatype<?>> dt = ValueParser.datatype(o.type(), ref.property(), ref.arrayIndex().isPresent()
                ? OptionalLong.of(ref.arrayIndex().getAsLong()) : OptionalLong.empty());
        if (dt.isEmpty()) {
            return;
        }
        try {
            dt.get().decode(v);
        } catch (BACnetProtocolException | RuntimeException e) {
            p.find(where(o, ref.property()), "is not a " + dt.get().name(), ok(v));
        }
    }

    private static String where(ObjectIdentifier o, PropertyIdentifier prop) {
        return Values.object(o) + " " + prop.name();
    }

    private static Optional<Long> number(Map<PropertyIdentifier, BACnetValue> values, PropertyIdentifier p) {
        return values.get(p) instanceof BACnetValue.Unsigned u ? Optional.of(u.value()) : Optional.empty();
    }

    private static Optional<String> text(Map<PropertyIdentifier, BACnetValue> values, PropertyIdentifier p) {
        if (values.get(p) instanceof BACnetValue.CharacterString c) {
            String t = Text.oneLine(c.text());
            return Optional.of(t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t);
        }
        return Optional.empty();
    }

    private static List<Integer> bits(BACnetValue.BitString b) {
        List<Integer> set = new ArrayList<>();
        for (int i = 0; i < b.length(); i++) {
            if (b.get(i)) {
                set.add(i);
            }
        }
        return set;
    }

    /** The normalised outcome of a value: its type, and the value itself only with {@code --include-values}. */
    private Map<String, Object> ok(BACnetValue v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "ok");
        Json.Raw json = (Json.Raw) Values.json(v);
        try {
            m.put("type", JsonReader.readObject(json.json()).get("type"));
        } catch (JsonException e) {
            m.put("type", "unknown");
        }
        if (includeValues) {
            m.put("value", json);
        }
        return m;
    }

    private Map<String, Object> result(Result r) {
        return r.ok() ? ok(r.value().get()) : outcome(r.failure().get());
    }

    private Map<String, Object> result(PropertyResult r) {
        if (r == null) {
            return Map.of("kind", "harness-error", "detail", "no result for the property");
        }
        if (r.value().isPresent()) {
            return ok(r.value().get());
        }
        return error(r.error().orElseThrow());
    }

    private static Map<String, Object> error(BACnetError e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "error");
        m.put("error", Map.of("class", e.errorClass().name(), "code", e.errorCode().name()));
        return m;
    }

    /** The normalised outcome of a failed request. */
    static Map<String, Object> outcome(BACnetException e) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (e) {
            case BACnetErrorException err -> {
                return error(err.error());
            }
            case BACnetRejectException r -> {
                m.put("kind", "reject");
                m.put("reason", r.reason().name());
            }
            case BACnetAbortException a -> {
                m.put("kind", "abort");
                m.put("reason", a.reason().name());
                m.put("fromServer", a.fromServer());
            }
            case BACnetTimeoutException t -> m.put("kind", "timeout");
            case BACnetDeviceNotFoundException d -> m.put("kind", "device-not-found");
            case BACnetProtocolException x -> {
                m.put("kind", "protocol-error");
                String msg = String.valueOf(x.getMessage());
                java.util.regex.Matcher id = java.util.regex.Pattern.compile("\\(report ([0-9a-f]{8})\\)$")
                        .matcher(msg);
                if (id.find()) {
                    m.put("report", id.group(1));
                }
            }
            case BACnetOverloadException o -> m.put("kind", "overload");
            case BACnetTransportException t -> m.put("kind", "transport-error");
            default -> m.put("kind", "harness-error");
        }
        return m;
    }

    private Map<String, Object> report(Probe p, List<Check> checks, List<Json.Raw> anomalies, int max) {
        BuildInfo build = BuildInfo.load();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schema", SCHEMA);
        r.put("id", String.format("%08x", RANDOM.nextInt()));
        r.put("time", Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString());
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("bacnet-cli", build.cli());
        tool.put("bacnet-common", build.common());
        tool.put("bacnet-client", build.client());
        r.put("tool", tool);
        r.put("java", cut(Runtime.version().toString(), 40));
        r.put("os", cut(System.getProperty("os.name", "unknown"), 40));
        r.put("dataLink", dataLink(p.session.network()));
        r.put("includeValues", includeValues);
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("timeoutMs", p.session.network().timeout().toMillis());
        settings.put("retries", p.session.network().retries());
        settings.put("maxObjects", max);
        r.put("settings", settings);
        r.put("peer", p.peer);
        List<Object> list = new ArrayList<>();
        for (Check c : checks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("check", c.name());
            m.put("outcome", c.outcome());
            m.put("expected", c.expected());
            if (!c.reason().isEmpty()) {
                m.put("reason", c.reason());
            }
            m.put("requests", c.requests());
            if (!c.facts().isEmpty()) {
                m.put("facts", c.facts());
            }
            List<Object> findings = new ArrayList<>();
            for (Finding f : c.findings()) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("where", f.where());
                x.put("problem", f.problem());
                x.put("actual", f.actual());
                findings.add(x);
            }
            m.put("findings", findings);
            if (c.more() > 0) {
                m.put("moreFindings", c.more());
            }
            list.add(m);
        }
        r.put("checks", list);
        r.put("anomalies", anomalies);
        return r;
    }

    private static String dataLink(NetworkSettings s) {
        if (s.secureConnect().isPresent()) {
            return "sc";
        }
        return s.bind().filter(a -> a instanceof Inet6Address).isPresent() ? "bip6" : "bip";
    }

    private static String cut(String s, int max) {
        String t = Text.oneLine(s);
        return t.length() > max ? t.substring(0, max) : t;
    }

    private void table(List<Check> checks, int anomalies) {
        Table t = new Table("CHECK", "OUTCOME", "REQUESTS", "DETAIL");
        for (Check c : checks) {
            String detail = c.reason();
            if (!c.findings().isEmpty()) {
                Finding f = c.findings().get(0);
                detail = f.where() + ": " + f.problem() + " (" + describe(f.actual()) + ")"
                        + (c.findings().size() + c.more() > 1 ? ", and " + (c.findings().size() + c.more() - 1)
                        + " more" : "");
            }
            t.row(c.name(), c.outcome(), c.requests(), detail);
        }
        context.print(t.render());
        Map<String, Long> counts = new TreeMap<>();
        checks.forEach(c -> counts.merge(c.outcome(), 1L, Long::sum));
        StringBuilder sb = new StringBuilder();
        counts.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ", ").append(v).append(' ').append(k));
        context.println(sb + (anomalies > 0 ? "; " + anomalies + " anomaly reports" : ""));
    }

    private static String describe(Map<String, Object> actual) {
        Object kind = actual.get("kind");
        if (actual.get("error") instanceof Map<?, ?> e) {
            return "error " + e.get("class") + ":" + e.get("code");
        }
        if (actual.containsKey("reason")) {
            return kind + " " + actual.get("reason");
        }
        if (actual.containsKey("type")) {
            return "a value of type " + actual.get("type");
        }
        return String.valueOf(kind);
    }
}
