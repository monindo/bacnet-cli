package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.ok;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.result;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.where;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.command.DeviceProbe.Answer;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.type.Datatype;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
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
 * {@code bacnet probe}: the checks of one device that change nothing, as a report that the user can send to the
 * maintainers. It writes no property and no configuration; each check has a bound on its requests. The one state that it
 * adds to the device is a short COV subscription, which it cancels.
 */
@Command(name = "probe", description = "Check how the command works with one device, on a test bench, and write a "
        + "report to a file: discovery, identity, arrays, error answers, grouped reads, the objects, COV, events, logs, "
        + "files, schedules, routers and time. Changes no value and no configuration. Makes short COV subscriptions, "
        + "then cancels them; --no-cov leaves them out. The report holds the address, the object names and the values "
        + "of the device. The command sends it to nobody.")
public final class ProbeCommand extends BaseCommand {

    /** The schema of the report. */
    public static final String SCHEMA = "bacnet-probe/2";
    /** The default of {@code --max-objects}. */
    static final int MAX_OBJECTS = 200;
    /** The largest {@code --max-objects}. */
    static final int MAX_MAX_OBJECTS = 5000;
    /** The most object types that the checks of each type cover. */
    static final int MAX_TYPES = 24;
    /** The longest text of the identity of the device, in characters. */
    static final int MAX_TEXT = 64;
    /** How long the probe waits for the anomaly reports that the libraries build after the checks. */
    static final Duration REPORT_WAIT = Duration.ofSeconds(2);
    /** The large property identifiers that a device must refuse cleanly or answer. */
    static final List<Long> LARGE_IDS = List.of(255L, 256L, 512L, 4096L, 70000L);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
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

    @Option(names = "--max-objects", paramLabel = "N", description = "Check at most N analog, binary and "
            + "multi-state objects, 1 to 5000. Default: 200.")
    private Integer maxObjects;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to wait for the I-Am of the device, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--no-cov", description = "Make no COV subscription: the command then adds no state to the "
            + "device.")
    private boolean noCov;

    @Option(names = "--file", paramLabel = "FILE", description = "Write the report to this file. Default: "
            + "probe-DATE-ID.json in the working directory.")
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
        if (out != null && !force && Files.exists(out, LinkOption.NOFOLLOW_LINKS)) {
            throw new CliException(ExitCode.USAGE, out + " exists: give --force to replace it");
        }
        Session session = context.session();
        session.reportAnomalies();
        List<Check> checks = new ArrayList<>();
        DeviceProbe p;
        List<Json.Raw> anomalies;
        try (AnomalyCapture capture = new AnomalyCapture(context.options().anomalyReports())) {
            p = new DeviceProbe(context, new Devices(context).resolve(device, false, Optional.empty()).device());
            context.note("probe of device " + p.dev.instance() + ": changes no value and no configuration");
            checks.add(discovery(p, window));
            checks.add(identity(p));
            if (!p.answered) {
                throw new CliException(ExitCode.NO_ANSWER, "device " + p.dev.instance() + " does not answer: no "
                        + "check was made");
            }
            // A device that was given by its address can answer no broadcast.
            p.session.client().knownDevice(p.dev).filter(d -> d.address() != null).ifPresent(d -> p.peer.putIfAbsent(
                    "address", ProbeReport.text(d.address().toString(), MAX_TEXT)));
            // Ctrl+C: no new request, then the client closes, which cancels the subscription that is open.
            Runnable unhook = session.beforeStop(p::stop);
            try {
                run(p, checks, new ProbeServiceChecks(context, p, window), max);
            } finally {
                unhook.run();
            }
            anomalies = capture.await(session.reportIds(), session.reportIds().isEmpty() ? Duration.ZERO
                    : REPORT_WAIT);
        }
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxObjects", max);
        limits.put("cov", !noCov);
        Map<String, Object> report = ProbeReport.document(context, SCHEMA, limits, p, checks, anomalies);
        String json = Json.write(report, true);
        // The result first: it is on the output also when the file cannot be written.
        if (format == OutputFormat.JSON) {
            context.println(json);
        } else {
            ProbeReport.table(context, checks, anomalies.size());
        }
        Path target = out != null ? out : context.host().directory().resolve(ProbeReport.fileName("probe", report));
        FileTransfer.writeLocal(target, (json + "\n").getBytes(StandardCharsets.UTF_8), force);
        ProbeReport.end(context, target, anomalies);
        return ExitCode.SUCCESS.code();
    }

    private void run(DeviceProbe p, List<Check> checks, ProbeServiceChecks more, int max)
            throws InterruptedException {
        checks.add(capabilities(p));
        p.running();
        checks.add(more.whoHas());
        checks.add(more.routers());
        checks.add(wildcard(p));
        checks.add(objectList(p));
        checks.add(arrayBounds(p));
        checks.add(unknownObject(p));
        checks.add(unknownProperty(p));
        checks.add(largeIds(p));
        p.running();
        checks.add(rpm(p));
        checks.add(more.readBatch());
        checks.add(more.allProperties(firstOfEachType(p)));
        checks.add(propertyList(p));
        p.running();
        checks.add(objectProperties(p, max));
        checks.add(segmentation(p));
        if (noCov) {
            checks.add(p.notApplicable("cov", "a first notification after each form of subscription", "--no-cov"));
            checks.add(p.notApplicable("cov-multiple", "a first notification after the subscription", "--no-cov"));
        } else {
            checks.add(more.cov());
            checks.add(more.covMultiple());
        }
        checks.add(more.monitor(!noCov));
        p.running();
        checks.add(more.events());
        checks.add(more.trendLogs());
        checks.add(more.files());
        checks.add(more.schedules());
        checks.add(more.auditLogs());
        checks.add(more.bbmdTables());
        checks.add(time(p));
    }

    // ---- the checks ---------------------------------------------------------------------------------------------

    private Check discovery(DeviceProbe p, Duration window) throws InterruptedException {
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
            return p.end("discovery", expected, "", ProbeReport.NO_ANSWER, Map.of(), 1);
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
        if (d.address() != null) {
            p.peer.put("address", ProbeReport.text(d.address().toString(), MAX_TEXT));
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

    private Check identity(DeviceProbe p) throws InterruptedException {
        String expected = "each identity property of the Device object, with its datatype";
        int start = p.requests;
        Map<PropertyIdentifier, BACnetValue> values = new HashMap<>();
        boolean timeouts = true;
        for (PropertyIdentifier prop : IDENTITY) {
            Answer r = p.read(p.deviceObject, PropertyReference.of(prop));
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
                return p.end("device-identity", expected, "", ProbeReport.NO_ANSWER, Map.of(), p.requests - start);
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

    private Check capabilities(DeviceProbe p) throws InterruptedException {
        String expected = "Protocol_Services_Supported and Protocol_Object_Types_Supported are bit strings";
        int start = p.requests;
        Map<String, Object> facts = new LinkedHashMap<>();
        for (PropertyIdentifier prop : List.of(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED)) {
            Answer r = p.read(p.deviceObject, PropertyReference.of(prop));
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

    private Check wildcard(DeviceProbe p) throws InterruptedException {
        String expected = "Object_Name of device,4194303 is the Object_Name of the device";
        int start = p.requests;
        ObjectIdentifier any = ObjectIdentifier.of(ObjectType.DEVICE, 4194303);
        Answer r = p.read(any, PropertyReference.of(PropertyIdentifier.OBJECT_NAME));
        if (!r.ok()) {
            p.find(where(any, PropertyIdentifier.OBJECT_NAME), "not read", outcome(r.failure().get()));
        } else if (p.name.isPresent() && !p.name.get().equals(r.value().get())) {
            p.find(where(any, PropertyIdentifier.OBJECT_NAME), "differs from the Object_Name of the device",
                    ok(r.value().get()));
        }
        return p.end("wildcard-instance", expected, Map.of(), p.requests - start);
    }

    private Check objectList(DeviceProbe p) throws InterruptedException {
        String expected = "Object_List[0] is the size, then the elements; the Device object is in the list";
        int start = p.requests;
        PropertyReference size = PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0);
        Answer r0 = p.read(p.deviceObject, size);
        long n = -1;
        if (r0.ok() && r0.value().get() instanceof BACnetValue.Unsigned u) {
            n = u.value();
        } else if (r0.ok()) {
            p.find(Values.object(p.deviceObject) + " object-list[0]", "is not an unsigned number", ok(r0.value().get()));
        } else {
            p.find(Values.object(p.deviceObject) + " object-list[0]", "not read", outcome(r0.failure().get()));
        }
        if (n >= 1) {
            Answer r1 = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 1));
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

    private Check arrayBounds(DeviceProbe p) throws InterruptedException {
        String expected = "object-list past its end gives property/invalid-array-index; an index on object-name "
                + "gives an error";
        int start = p.requests;
        if (p.objects.isEmpty()) {
            return p.notApplicable("array-bounds", expected, "the Object_List was not read");
        }
        Answer past = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST,
                p.objects.size() + 1L));
        if (!past.error(ErrorClass.PROPERTY, ErrorCode.INVALID_ARRAY_INDEX)) {
            p.find(Values.object(p.deviceObject) + " object-list[" + (p.objects.size() + 1) + "]", "expected property/invalid-array-index",
                    past.actual());
        }
        Answer scalar = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_NAME, 1));
        if (!scalar.error(ErrorClass.PROPERTY, ErrorCode.PROPERTY_IS_NOT_AN_ARRAY, ErrorCode.INVALID_ARRAY_INDEX)) {
            p.find(Values.object(p.deviceObject) + " object-name[1]", "expected property/property-is-not-an-array or invalid-array-index",
                    scalar.actual());
        }
        return p.end("array-bounds", expected, Map.of(), p.requests - start);
    }

    private Check unknownObject(DeviceProbe p) throws InterruptedException {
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
        Answer r = p.read(missing, PropertyReference.of(PropertyIdentifier.OBJECT_NAME));
        if (!r.error(ErrorClass.OBJECT, ErrorCode.UNKNOWN_OBJECT)) {
            p.find(where(missing, PropertyIdentifier.OBJECT_NAME), "expected object/unknown-object", r.actual());
        }
        return p.end("unknown-object", expected, Map.of(), p.requests - start);
    }

    private Check unknownProperty(DeviceProbe p) throws InterruptedException {
        String expected = "present-value of the Device object gives property/unknown-property";
        int start = p.requests;
        Answer r = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE));
        if (!r.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
            p.find(where(p.deviceObject, PropertyIdentifier.PRESENT_VALUE), "expected property/unknown-property",
                    r.actual());
        }
        return p.end("unknown-property", expected, Map.of(), p.requests - start);
    }

    private Check largeIds(DeviceProbe p) throws InterruptedException {
        String expected = "property identifiers 255, 256, 512, 4096 and 70000 give a value or "
                + "property/unknown-property, never a Reject";
        int start = p.requests;
        for (long id : LARGE_IDS) {
            PropertyIdentifier prop = PropertyIdentifier.of(id);
            Answer r = p.read(p.deviceObject, PropertyReference.of(prop));
            if (!r.ok() && !r.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
                p.find(Values.object(p.deviceObject) + " property " + id, "expected a value or property/unknown-property", r.actual());
            }
        }
        return p.end("large-property-identifiers", expected, Map.of(), p.requests - start);
    }

    private Check rpm(DeviceProbe p) throws InterruptedException {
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

    private void rpmOrder(DeviceProbe p, String what, List<ReadAccessSpecification> specs, boolean lastFails)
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

    private Check propertyList(DeviceProbe p) throws InterruptedException {
        String expected = "Property_List of each type has the properties of ALL, without Object_Identifier, "
                + "Object_Name, Object_Type and Property_List";
        if (!p.executes("read-property-multiple")) {
            return p.notApplicable("property-list", expected, "Protocol_Services_Supported has no "
                    + "ReadPropertyMultiple, so ALL cannot be read");
        }
        int start = p.requests;
        Answer first = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.PROPERTY_LIST));
        if (first.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
            return p.end("property-list", expected, "the Device object has no Property_List",
                    ProbeReport.NOT_APPLICABLE, Map.of(), p.requests - start);
        }
        int types = 0;
        for (ObjectIdentifier o : firstOfEachType(p)) {
            types++;
            Answer list = o.equals(p.deviceObject) ? first
                    : p.read(o, PropertyReference.of(PropertyIdentifier.PROPERTY_LIST));
            if (!list.ok()) {
                p.find(where(o, PropertyIdentifier.PROPERTY_LIST), "not read", list.actual());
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

    private Check objectProperties(DeviceProbe p, int max) throws InterruptedException {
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
            point(p, o, m);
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

    /** Keeps the name, the value and the units of an object for the report: the user compares some with another tool. */
    private static void point(DeviceProbe p, ObjectIdentifier o, Map<PropertyIdentifier, PropertyResult> m) {
        if (p.points.size() >= ProbeReport.MAX_POINTS) {
            p.morePoints++;
            return;
        }
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("object", Values.object(o));
        for (PropertyIdentifier prop : List.of(PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.PRESENT_VALUE,
                PropertyIdentifier.STATUS_FLAGS, PropertyIdentifier.UNITS, PropertyIdentifier.NUMBER_OF_STATES)) {
            PropertyResult r = m.get(prop);
            if (r != null) {
                point.put(prop.name(), r.value().map(v -> ProbeReport.text(Values.plain(v), ProbeReport.MAX_VALUE))
                        .orElse(null));
            }
        }
        p.points.add(point);
    }

    private Check segmentation(DeviceProbe p) throws InterruptedException {
        String expected = "the whole Object_List in one answer, segmented when it does not fit";
        int start = p.requests;
        Answer r = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_LIST));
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
            p.find(where(p.deviceObject, PropertyIdentifier.OBJECT_LIST), "not read whole", r.actual());
        }
        return p.end("segmentation", expected, reason, p.clean() ? ProbeReport.PASS : ProbeReport.FAIL,
                Map.of("segmentation", Ascii.lower(seg.name())), p.requests - start);
    }

    private Check time(DeviceProbe p) throws InterruptedException {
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
            return p.end("time", expected, "the device gives no Local_Date and Local_Time",
                    ProbeReport.NOT_APPLICABLE, Map.of(), p.requests - start);
        } catch (BACnetException e) {
            p.find(where(p.deviceObject, PropertyIdentifier.LOCAL_DATE), "not read", outcome(e));
            return p.end("time", expected, Map.of(), p.requests - start);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private List<ObjectIdentifier> firstOfEachType(DeviceProbe p) {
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

    private void datatype(DeviceProbe p, ObjectIdentifier o, PropertyReference ref, BACnetValue v) {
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

    private static Optional<Long> number(Map<PropertyIdentifier, BACnetValue> values, PropertyIdentifier p) {
        return values.get(p) instanceof BACnetValue.Unsigned u ? Optional.of(u.value()) : Optional.empty();
    }

    private static Optional<String> text(Map<PropertyIdentifier, BACnetValue> values, PropertyIdentifier p) {
        if (values.get(p) instanceof BACnetValue.CharacterString c) {
            return Optional.of(ProbeReport.text(c.text(), MAX_TEXT));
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
}
