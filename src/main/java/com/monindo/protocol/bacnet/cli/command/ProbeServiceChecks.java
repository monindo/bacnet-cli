package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.ok;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.result;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.where;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.command.DeviceProbe.Answer;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryParameters;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditQueryByTarget;
import com.monindo.protocol.bacnet.type.COVReference;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The checks of {@code probe} beyond the properties of the objects: discovery by object, routers, grouped reads,
 * subscriptions, logs, files, schedules and BBMD tables. None of them changes a value or a configuration. A COV
 * subscription is a state of the device: it is short, and cancelled after its check; closing the session cancels it too.
 */
final class ProbeServiceChecks {

    /** The lifetime of a COV subscription: the device forgets it after this time when the cancel is lost. */
    static final Duration COV_LIFETIME = Duration.ofSeconds(60);
    /** The time for a first notification, after the time of a request with its retries. */
    static final Duration NOTIFICATION_WAIT = Duration.ofSeconds(2);
    /** The most objects that a check tries, for each type. */
    static final int MAX_EACH = 3;
    /** The most object types whose properties are all read. */
    static final int MAX_ALL = 5;
    /** The records of one ReadRange. */
    static final int RECORDS = 10;
    /** The most routers in the report. */
    static final int MAX_ROUTERS = 32;

    private static final PropertyReference PRESENT_VALUE = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
    private static final PropertyReference BUFFER = PropertyReference.of(PropertyIdentifier.LOG_BUFFER);
    private static final ObjectType[] POINTS = {ObjectType.ANALOG_INPUT, ObjectType.ANALOG_OUTPUT,
        ObjectType.ANALOG_VALUE, ObjectType.BINARY_INPUT, ObjectType.BINARY_OUTPUT, ObjectType.BINARY_VALUE,
        ObjectType.MULTI_STATE_INPUT, ObjectType.MULTI_STATE_OUTPUT, ObjectType.MULTI_STATE_VALUE};

    private final Context context;
    private final DeviceProbe p;
    private final Duration window;

    /**
     * Makes the checks.
     *
     * @param context the run
     * @param p the device, after the checks of its identity and its object list
     * @param window how long to wait for the answers to a broadcast
     */
    ProbeServiceChecks(Context context, DeviceProbe p, Duration window) {
        this.context = context;
        this.p = p;
        this.window = window;
    }

    Check whoHas() throws InterruptedException {
        String expected = "an I-Have of the device to a Who-Has by object and to a Who-Has by name";
        if (!p.executes("who-has")) {
            return p.notApplicable("who-has", expected, "Protocol_Services_Supported has no Who-Has");
        }
        int asked = 0;
        int answers = 0;
        if (mine("who-has by object", p.session.client().whoHas(p.deviceObject, window))) {
            answers++;
        }
        asked++;
        if (p.name.isPresent() && p.name.get() instanceof BACnetValue.CharacterString c && !c.text().isEmpty()) {
            asked++;
            if (mine("who-has by name", p.session.client().whoHas(c.text(), window))) {
                answers++;
            }
        }
        if (answers == 0) {
            return p.end("who-has", expected, "the broadcast can be stopped by the network", ProbeReport.NO_ANSWER,
                    Map.of(), asked);
        }
        return p.end("who-has", expected, Map.of("answers", answers), asked);
    }

    private boolean mine(String what, CompletionStage<List<ObjectLocation>> stage) throws InterruptedException {
        try {
            List<ObjectLocation> own = p.session.await(stage, window).stream()
                    .filter(l -> l.device().equals(p.dev)).toList();
            if (own.isEmpty()) {
                p.find(what, "no answer of the device", Map.of("kind", "timeout"));
            } else if (own.stream().noneMatch(l -> l.object().equals(p.deviceObject))) {
                p.find(what, "the answer names another object", Map.of("kind", "ok"));
            }
            return !own.isEmpty();
        } catch (BACnetException e) {
            p.find(what, "failed", outcome(e));
            return false;
        }
    }

    Check routers() throws InterruptedException {
        String expected = "each router announces its networks; no answer means a network without a router";
        try {
            CompletionStage<List<RouterAnnouncement>> asked = p.session.client().discoverRouters(window);
            CompletionStage<Optional<NetworkNumber>> network = p.session.client().discoverNetworkNumber(window);
            List<RouterAnnouncement> routers = p.session.await(asked, window);
            Optional<NetworkNumber> number = p.session.await(network, window);
            if (routers.isEmpty() && number.isEmpty()) {
                return p.end("routers", expected, "no router answers on this network", ProbeReport.NOT_APPLICABLE,
                        Map.of(), 2);
            }
            Map<String, Object> facts = new LinkedHashMap<>();
            number.ifPresent(n -> facts.put("network", n.number()));
            facts.put("routers", routers.stream().limit(MAX_ROUTERS).map(r -> Map.of("address",
                    ProbeReport.text(r.router().toString(), ProbeReport.MAX_VALUE), "networks",
                    r.networks().stream().limit(MAX_ROUTERS).toList())).toList());
            return p.end("routers", expected, facts, 2);
        } catch (BACnetException e) {
            p.find("who-is-router-to-network", "failed", outcome(e));
            return p.end("routers", expected, Map.of(), 2);
        }
    }

    Check readBatch() throws InterruptedException {
        String expected = "a grouped read gives the same values and errors as one ReadProperty for each property";
        int start = p.requests;
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>(List.of(
                Reads.ref(p.deviceObject, PropertyIdentifier.OBJECT_NAME),
                Reads.ref(p.deviceObject, PropertyIdentifier.VENDOR_IDENTIFIER),
                Reads.ref(p.deviceObject, PropertyIdentifier.PRESENT_VALUE)));
        p.first(MAX_EACH, POINTS).forEach(o -> refs.add(Reads.ref(o, PropertyIdentifier.OBJECT_NAME)));
        List<PropertyResult> grouped;
        p.requests++;
        try {
            grouped = Reads.batch(context, p.dev, refs);
        } catch (BACnetException e) {
            p.find("grouped read", "failed", outcome(e));
            return p.end("read-batch", expected, Map.of(), p.requests - start);
        }
        for (int i = 0; i < refs.size(); i++) {
            Answer one = p.read(refs.get(i).getKey(), refs.get(i).getValue());
            if (!one.actual().equals(result(grouped.get(i)))) {
                p.find(where(refs.get(i).getKey(), refs.get(i).getValue().property()),
                        "the grouped read gives another result than ReadProperty", result(grouped.get(i)));
            }
        }
        return p.end("read-batch", expected, Map.of("properties", refs.size()), p.requests - start);
    }

    Check allProperties(List<ObjectIdentifier> firsts) throws InterruptedException {
        String expected = "every property of an object, with ALL; else with Property_List, else the common ones";
        int start = p.requests;
        Map<String, Object> methods = new LinkedHashMap<>();
        boolean other = false;
        for (ObjectIdentifier o : firsts.stream().limit(MAX_ALL).toList()) {
            p.requests++;
            try {
                Reads.AllProperties all = Reads.all(context, p.dev, o);
                methods.put(o.type().name(), all.method());
                other |= !all.method().equals("all");
                if (all.results().stream().noneMatch(PropertyResult::isSuccess)) {
                    p.find(Values.object(o), "gives no property", Map.of("kind", "ok"));
                }
            } catch (BACnetException e) {
                p.find(Values.object(o), "not read", outcome(e));
            }
        }
        Map<String, Object> facts = Map.of("methods", methods);
        if (p.clean() && other && p.executes("read-property-multiple")) {
            return p.end("all-properties", expected, "the device refuses ALL, and the command reads another way",
                    ProbeReport.VARIANT, facts, p.requests - start);
        }
        return p.end("all-properties", expected, facts, p.requests - start);
    }

    // ---- subscriptions ------------------------------------------------------------------------------------------

    /** Keeps the first item or the failure of a publisher. Thread-safe. */
    private static final class First<T> implements Flow.Subscriber<T> {
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription.set(s);
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(T t) {
            result.complete(t);
        }

        @Override
        public void onError(Throwable t) {
            result.completeExceptionally(t);
        }

        @Override
        public void onComplete() {
            result.cancel(false); // the client closes: neither an item nor a failure
        }

        /** Waits for the first item or the failure, then cancels the subscription. */
        void await(Duration max) throws InterruptedException {
            try {
                result.get(max.toMillis(), TimeUnit.MILLISECONDS);
            } catch (ExecutionException | TimeoutException | CancellationException e) {
                // item() and failure() tell what came
            } finally {
                Flow.Subscription s = subscription.get();
                if (s != null) {
                    s.cancel();
                }
            }
        }

        Optional<T> item() {
            return result.state() == Future.State.SUCCESS ? Optional.of(result.resultNow()) : Optional.empty();
        }

        Optional<Throwable> failure() {
            return result.state() == Future.State.FAILED ? Optional.of(result.exceptionNow()) : Optional.empty();
        }
    }

    private <T> First<T> first(Flow.Publisher<T> publisher) throws InterruptedException {
        p.running();
        First<T> f = new First<>();
        p.requests += 2;
        publisher.subscribe(f);
        f.await(p.session.network().timeout().multipliedBy(p.session.network().retries() + 1L)
                .plus(NOTIFICATION_WAIT));
        p.running();
        return f;
    }

    private static boolean noCov(Optional<Throwable> failure) {
        return failure.isPresent() && failure.get() instanceof BACnetException e && DeviceProbe.error(e,
                ErrorCode.NOT_COV_PROPERTY, ErrorCode.OPTIONAL_FUNCTIONALITY_NOT_SUPPORTED);
    }

    private static Map<String, Object> actual(Throwable t) {
        return t instanceof BACnetException e ? outcome(e) : Map.of("kind", "harness-error");
    }

    /** The result of one form of subscription. */
    private enum Cov { WORKS, SILENT, FAILED, REFUSED }

    private Cov subscribe(String what, List<ObjectIdentifier> objects, CovOptions options)
            throws InterruptedException {
        for (ObjectIdentifier o : objects) {
            First<CovNotification> f = first(p.session.client().subscribeCov(p.dev, o, options));
            if (f.item().isPresent()) {
                CovNotification n = f.item().get();
                if (n.confirmed() != options.isConfirmed()) {
                    p.find(Values.object(o) + " " + what, "the notification is not of the kind that was asked",
                            Map.of("kind", "ok"));
                    return Cov.FAILED;
                }
                if (n.values().stream().noneMatch(v -> v.reference().property()
                        .equals(PropertyIdentifier.PRESENT_VALUE))) {
                    p.find(Values.object(o) + " " + what, "the notification has no present-value",
                            Map.of("kind", "ok"));
                    return Cov.FAILED;
                }
                return Cov.WORKS;
            }
            if (f.failure().isEmpty()) {
                p.find(Values.object(o) + " " + what, "no first notification after the subscription",
                        Map.of("kind", "timeout"));
                return Cov.SILENT;
            }
            if (!noCov(f.failure())) {
                p.find(Values.object(o) + " " + what, "the subscription failed", actual(f.failure().get()));
                return Cov.FAILED;
            }
        }
        return Cov.REFUSED;
    }

    Check cov() throws InterruptedException {
        String expected = "a first notification after each form of subscription, confirmed and unconfirmed";
        List<ObjectIdentifier> objects = p.first(MAX_EACH, POINTS);
        if (objects.isEmpty()) {
            return p.notApplicable("cov", expected, "the device has no analog, binary or multi-state object");
        }
        boolean object = p.executes("subscribe-cov");
        boolean property = p.executes("subscribe-cov-property");
        if (!object && !property) {
            return p.notApplicable("cov", expected, "Protocol_Services_Supported has no SubscribeCOV");
        }
        int start = p.requests;
        Map<String, Object> facts = new LinkedHashMap<>();
        CovOptions base = CovOptions.defaults().lifetime(COV_LIFETIME);
        for (boolean confirmed : new boolean[] {false, true}) {
            String kind = confirmed ? "confirmed" : "unconfirmed";
            if (object) {
                facts.put("object-" + kind, subscribe("subscribe-cov " + kind, objects, base.confirmed(confirmed)));
            }
            if (property) {
                facts.put("property-" + kind, subscribe("subscribe-cov-property " + kind, objects,
                        base.confirmed(confirmed).property(PRESENT_VALUE)));
            }
        }
        List<Object> got = List.copyOf(facts.values());
        facts.replaceAll((k, v) -> name((Cov) v));
        return covEnd("cov", expected, got, facts, p.requests - start);
    }

    private static String name(Cov c) {
        return switch (c) {
            case WORKS -> "works";
            case SILENT -> "no-first-notification";
            case FAILED -> "failed";
            case REFUSED -> "not-supported";
        };
    }

    private Check covEnd(String name, String expected, List<Object> got, Map<String, Object> facts, int sent) {
        if (got.contains(Cov.FAILED)) {
            return p.end(name, expected, facts, sent);
        }
        if (got.contains(Cov.SILENT)) {
            return p.end(name, expected, "the device accepts the subscription and sends no first notification",
                    ProbeReport.VARIANT, facts, sent);
        }
        if (!got.contains(Cov.WORKS)) {
            return p.end(name, expected, "the objects that were tried do not support COV",
                    ProbeReport.NOT_APPLICABLE, facts, sent);
        }
        return p.end(name, expected, facts, sent);
    }

    Check covMultiple() throws InterruptedException {
        String expected = "one subscription to two objects gives a first notification";
        List<ObjectIdentifier> objects = p.first(2, POINTS);
        if (objects.isEmpty() || !p.executes("subscribe-cov-property-multiple")) {
            return p.notApplicable("cov-multiple", expected, objects.isEmpty()
                    ? "the device has no analog, binary or multi-state object"
                    : "Protocol_Services_Supported has no SubscribeCOVPropertyMultiple");
        }
        int start = p.requests;
        First<CovNotification> f = first(p.session.client().subscribeCovMultiple(p.dev, objects.stream()
                .map(o -> new COVSubscriptionSpecification(o, List.of(new COVReference(PRESENT_VALUE,
                        Optional.empty(), false)))).toList(), CovOptions.defaults().lifetime(COV_LIFETIME)));
        Cov got = Cov.WORKS;
        if (f.failure().isPresent()) {
            got = noCov(f.failure()) ? Cov.REFUSED : Cov.FAILED;
            if (got == Cov.FAILED) {
                p.find("subscribe-cov-property-multiple", "the subscription failed", actual(f.failure().get()));
            }
        } else if (f.item().isEmpty()) {
            got = Cov.SILENT;
            p.find("subscribe-cov-property-multiple", "no first notification after the subscription",
                    Map.of("kind", "timeout"));
        }
        return covEnd("cov-multiple", expected, List.of(got), Map.of("objects", objects.size()), p.requests - start);
    }

    Check monitor(boolean cov) throws InterruptedException {
        String expected = "the value of a point, with COV when the device has it, and with reads at an interval";
        List<ObjectIdentifier> objects = p.first(1, POINTS);
        if (objects.isEmpty()) {
            return p.notApplicable("monitor", expected, "the device has no analog, binary or multi-state object");
        }
        int start = p.requests;
        ObjectIdentifier o = objects.get(0);
        Map<String, Object> facts = new LinkedHashMap<>();
        MonitorOptions base = MonitorOptions.defaults().pollInterval(MonitorOptions.MIN_POLL_INTERVAL);
        if (cov) {
            follow(o, "with COV", base.cov(CovOptions.defaults().lifetime(COV_LIFETIME)), facts, "default");
        }
        follow(o, "with reads", base.pollOnly(), facts, "poll-only");
        return p.end("monitor", expected, facts, p.requests - start);
    }

    private void follow(ObjectIdentifier o, String what, MonitorOptions options, Map<String, Object> facts,
            String key) throws InterruptedException {
        First<ValueUpdate> f = first(p.session.client().monitor(p.dev, o, PRESENT_VALUE, options));
        if (f.item().isEmpty()) {
            p.find(where(o, PropertyIdentifier.PRESENT_VALUE) + " " + what, "gives no value",
                    f.failure().map(ProbeServiceChecks::actual).orElse(Map.of("kind", "timeout")));
            return;
        }
        ValueUpdate u = f.item().get();
        if (u.failure().isPresent()) {
            p.find(where(o, PropertyIdentifier.PRESENT_VALUE) + " " + what, "not read", outcome(u.failure().get()));
        }
        // Not the source: the first value can come from a read or from a notification, whichever is first.
        facts.put(key, u.value().isPresent() ? "value" : "error");
    }

    // ---- events, logs, files ------------------------------------------------------------------------------------

    /** One request of {@link #events}. */
    @FunctionalInterface
    private interface Count {
        int get() throws BACnetException, InterruptedException;
    }

    Check events() throws InterruptedException {
        String expected = "each announced service of GetEventInformation, GetAlarmSummary and GetEnrollmentSummary "
                + "gives a list";
        int start = p.requests;
        Map<String, Object> facts = new LinkedHashMap<>();
        count("get-event-information", facts, () -> p.session.await(p.session.client().getEventInformation(p.dev))
                .summaries().size());
        count("get-alarm-summary", facts, () -> p.session.await(p.session.client().getAlarmSummary(p.dev)).size());
        count("get-enrollment-summary", facts, () -> p.session.await(p.session.client().getEnrollmentSummary(p.dev,
                EnrollmentFilter.all())).size());
        if (p.requests == start) {
            return p.notApplicable("events", expected, "Protocol_Services_Supported has none of these services");
        }
        return p.end("events", expected, facts, p.requests - start);
    }

    private void count(String service, Map<String, Object> facts, Count c) throws InterruptedException {
        if (!p.executes(service)) {
            return;
        }
        p.requests++;
        try {
            facts.put(service, c.get());
        } catch (BACnetException e) {
            p.find(service, "failed", outcome(e));
        }
    }

    Check trendLogs() throws InterruptedException {
        String expected = "ReadRange by position, by time and by sequence number gives log records";
        List<ObjectIdentifier> logs = new ArrayList<>(p.first(MAX_EACH, ObjectType.TREND_LOG));
        logs.addAll(p.first(MAX_EACH, ObjectType.TREND_LOG_MULTIPLE));
        logs.addAll(p.first(MAX_EACH, ObjectType.EVENT_LOG));
        if (logs.isEmpty()) {
            return p.notApplicable("trend-logs", expected, "the device has no Trend Log, Trend Log Multiple or Event "
                    + "Log object");
        }
        if (!p.executes("read-range")) {
            return p.notApplicable("trend-logs", expected, "Protocol_Services_Supported has no ReadRange");
        }
        int start = p.requests;
        long records = 0;
        for (ObjectIdentifier o : logs) {
            Optional<ReadRangeResult> first = range(o, "by position", new RangeSpec.ByPosition(1, RECORDS));
            if (first.isEmpty() || first.get().itemCount() == 0) {
                continue;
            }
            records += first.get().itemCount();
            // Records after a time in the past: the answer gives the sequence number of the first one.
            Optional<ReadRangeResult> time = range(o, "by time", new RangeSpec.ByTime(
                    new BACnetValue.Date(2000, 1, 1, 6), new BACnetValue.Time(0, 0, 0, 0), RECORDS));
            if (time.isEmpty() || time.get().itemCount() == 0) {
                continue;
            }
            if (time.get().firstSequenceNumber().isEmpty()) {
                p.find(where(o, PropertyIdentifier.LOG_BUFFER) + " by time", "gives no first sequence number",
                        Map.of("kind", "ok"));
                continue;
            }
            range(o, "by sequence number", new RangeSpec.BySequenceNumber(time.get().firstSequenceNumber()
                    .getAsLong(), RECORDS));
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("logs", logs.size());
        facts.put("records", records);
        return p.end("trend-logs", expected, facts, p.requests - start);
    }

    private Optional<ReadRangeResult> range(ObjectIdentifier o, String how, RangeSpec spec)
            throws InterruptedException {
        p.requests++;
        String at = where(o, PropertyIdentifier.LOG_BUFFER) + " " + how;
        try {
            ReadRangeResult r = p.session.await(p.session.client().readRange(p.dev, o, BUFFER, spec));
            Datatype<?> type = o.type().equals(ObjectType.TREND_LOG) ? TrendCommand.RECORDS
                    : o.type().equals(ObjectType.EVENT_LOG) ? EventLogCommand.RECORDS : TrendCommand.MULTIPLE;
            decode(at, type, new BACnetValue.ValueList(r.itemData()));
            return Optional.of(r);
        } catch (BACnetException e) {
            p.find(at, "ReadRange failed", outcome(e));
            return Optional.empty();
        }
    }

    private void decode(String at, Datatype<?> type, BACnetValue v) {
        try {
            type.decode(v);
        } catch (BACnetProtocolException | RuntimeException e) {
            p.find(at, "does not decode as " + type.name(), ok(v));
        }
    }

    Check files() throws InterruptedException {
        String expected = "a read with the access method of the file; a start after the end gives "
                + "services/invalid-file-start-position";
        List<ObjectIdentifier> files = p.first(MAX_EACH, ObjectType.FILE);
        if (files.isEmpty() || !p.executes("atomic-read-file")) {
            return p.notApplicable("files", expected, files.isEmpty() ? "the device has no File object"
                    : "Protocol_Services_Supported has no AtomicReadFile");
        }
        int start = p.requests;
        int denied = 0;
        for (ObjectIdentifier f : files) {
            boolean record;
            p.requests++;
            try {
                record = FileTransfer.recordAccess(context, p.dev, f);
            } catch (CliException e) {
                p.find(where(f, PropertyIdentifier.FILE_ACCESS_METHOD), "not read", Map.of("kind", "ok"));
                continue;
            } catch (BACnetException e) {
                p.find(where(f, PropertyIdentifier.FILE_ACCESS_METHOD), "not read", outcome(e));
                continue;
            }
            Optional<BACnetException> first = readFile(f, record, 0);
            if (first.isPresent()) {
                if (DeviceProbe.error(first.get(), ErrorCode.FILE_ACCESS_DENIED, ErrorCode.READ_ACCESS_DENIED)) {
                    denied++;
                } else if (!DeviceProbe.error(first.get(), ErrorCode.INVALID_FILE_START_POSITION)) {
                    p.find(Values.object(f) + " start 0", "not read", outcome(first.get()));
                }
                continue;
            }
            Answer size = p.read(f, PropertyReference.of(record ? PropertyIdentifier.RECORD_COUNT
                    : PropertyIdentifier.FILE_SIZE));
            if (size.value().orElse(null) instanceof BACnetValue.Unsigned u && u.value() < Integer.MAX_VALUE - 1) {
                Optional<BACnetException> past = readFile(f, record, u.value() + 1);
                if (past.isEmpty() || !DeviceProbe.error(past.get(), ErrorCode.INVALID_FILE_START_POSITION)) {
                    p.find(Values.object(f) + " start " + (u.value() + 1), "expected "
                            + "services/invalid-file-start-position", past.map(ProbeReport::outcome)
                            .orElse(Map.of("kind", "ok")));
                }
            }
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("files", files.size());
        facts.put("denied", denied);
        return p.end("files", expected, facts, p.requests - start);
    }

    private Optional<BACnetException> readFile(ObjectIdentifier f, boolean record, long start)
            throws InterruptedException {
        p.requests++;
        try {
            if (record) {
                p.session.await(p.session.client().atomicReadFileRecords(p.dev, f, start, 1));
            } else {
                p.session.await(p.session.client().atomicReadFile(p.dev, f, start, FileTransfer.chunk(context,
                        p.dev)));
            }
            return Optional.empty();
        } catch (BACnetException e) {
            return Optional.of(e);
        }
    }

    Check schedules() throws InterruptedException {
        String expected = "Weekly_Schedule, Exception_Schedule and Date_List decode";
        List<ObjectIdentifier> schedules = p.first(MAX_EACH, ObjectType.SCHEDULE);
        List<ObjectIdentifier> calendars = p.first(MAX_EACH, ObjectType.CALENDAR);
        if (schedules.isEmpty() && calendars.isEmpty()) {
            return p.notApplicable("schedules", expected, "the device has no Schedule and no Calendar object");
        }
        int start = p.requests;
        for (ObjectIdentifier o : schedules) {
            property(o, PropertyIdentifier.WEEKLY_SCHEDULE, ScheduleCommand.WEEKLY, true);
            property(o, PropertyIdentifier.EXCEPTION_SCHEDULE, Datatypes.listOf(SpecialEvent.TYPE), true);
        }
        for (ObjectIdentifier o : calendars) {
            property(o, PropertyIdentifier.DATE_LIST, Datatypes.listOf(CalendarEntry.TYPE), false);
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("schedules", schedules.size());
        facts.put("calendars", calendars.size());
        return p.end("schedules", expected, facts, p.requests - start);
    }

    private void property(ObjectIdentifier o, PropertyIdentifier prop, Datatype<?> type, boolean optional)
            throws InterruptedException {
        Answer a = p.read(o, PropertyReference.of(prop));
        if (a.ok()) {
            decode(where(o, prop), type, a.value().get());
        } else if (!optional || !a.error(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY)) {
            p.find(where(o, prop), "not read", a.actual());
        }
    }

    Check auditLogs() throws InterruptedException {
        String expected = "AuditLogQuery gives the records about the device";
        List<ObjectIdentifier> logs = p.first(MAX_EACH, ObjectType.AUDIT_LOG);
        if (logs.isEmpty()) {
            return p.notApplicable("audit-logs", expected, "the device has no Audit Log object");
        }
        int start = p.requests;
        int records = 0;
        AuditLogQueryParameters about = new AuditLogQueryParameters.OfByTarget(new AuditQueryByTarget(p.deviceObject,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), 0));
        for (ObjectIdentifier o : logs) {
            p.requests++;
            try {
                AuditLogQueryAck ack = p.session.await(p.session.client().auditLogQuery(p.dev,
                        new AuditLogQueryRequest(o, about, Optional.empty(), RECORDS)));
                records += ack.records().size();
            } catch (BACnetException e) {
                if (Failure.unsupported(e)) {
                    return p.end("audit-logs", expected, "the device does not execute AuditLogQuery",
                            ProbeReport.NOT_APPLICABLE, Map.of(), p.requests - start);
                }
                p.find(Values.object(o), "AuditLogQuery failed", outcome(e));
            }
        }
        return p.end("audit-logs", expected, Map.of("records", records), p.requests - start);
    }

    Check bbmdTables() throws InterruptedException {
        String expected = "a BBMD gives its two tables; another device refuses";
        Optional<InetSocketAddress> at = p.found.or(() -> p.session.client()
                .knownDevice(p.dev)).map(DiscoveredDevice::address).filter(a -> !a.isRemote())
                .map(BACnetAddress::socketAddress).filter(a -> a.getAddress() instanceof Inet4Address);
        if (at.isEmpty()) {
            return p.notApplicable("bbmd-tables", expected, "the device has no BACnet/IP address on this network");
        }
        Map<String, Object> facts = new LinkedHashMap<>();
        List<BACnetException> failures = new ArrayList<>();
        try {
            facts.put("broadcast-distribution", p.session.await(p.session.client()
                    .readBroadcastDistributionTable(at.get())).size());
        } catch (BACnetException e) {
            failures.add(e);
        }
        try {
            facts.put("foreign-devices", p.session.await(p.session.client().readForeignDeviceTable(at.get())).size());
        } catch (BACnetException e) {
            failures.add(e);
        }
        // The client reports a refusal and a bad answer as the same failure; only a bad answer has an anomaly report.
        for (BACnetException e : failures) {
            Map<String, Object> actual = outcome(e);
            if (actual.containsKey("report")) {
                p.find("bbmd table", "does not decode", actual);
            }
        }
        if (failures.size() == 2 && p.clean()) {
            boolean silent = failures.stream().allMatch(e -> e instanceof BACnetTimeoutException);
            return p.end("bbmd-tables", expected, silent ? "no answer: the device is probably not a BBMD"
                    : "the device is not a BBMD", silent ? ProbeReport.NO_ANSWER : ProbeReport.NOT_APPLICABLE,
                    Map.of(), 2);
        }
        return p.end("bbmd-tables", expected, facts, 2);
    }
}
