package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Peers;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.OnWrite;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.server.ScheduledWrite;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.DeviceControlPolicy;
import com.monindo.protocol.bacnet.server.FileWritePolicy;
import com.monindo.protocol.bacnet.server.ListElementPolicy;
import com.monindo.protocol.bacnet.server.ObjectManagementPolicy;
import com.monindo.protocol.bacnet.server.RemoteDeviceControl;
import com.monindo.protocol.bacnet.server.RemoteObjectManagement;
import com.monindo.protocol.bacnet.server.RemoteWrite;
import com.monindo.protocol.bacnet.server.WriteHandler;
import com.monindo.protocol.bacnet.server.WritePolicy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * The writes of {@code serve}. A write is permitted only with both locks: the requester is in
 * {@code writes.allow-from} (over BACnet/SC: {@code writes.allow-secure-connect} is set), and the object is {@code writable} in the file, at one of its {@code priorities}, on
 * Present_Value, or the network created it. For a {@code writable} Schedule or Calendar, it is a write of its
 * configuration. For a {@code writable} File object, it is a write of File_Size. Then the {@code on-write} program of the object runs, and the server waits for it before it answers.
 *
 * <p>The program must start within {@link #START_WAIT}: when every slot is busy for longer, the write is refused and
 * nothing runs, so a write that the client has given up on never acts later. A program that fails sets Reliability to
 * unreliable-other; with {@code on-failure: revert} the write is refused, with {@code keep} it is applied. The next
 * run that succeeds clears Reliability.
 *
 * <p>The rules come from the configuration that {@link #config} last set, so that a reload changes them at once.
 * Thread-safe.
 */
final class Writes implements AutoCloseable {

    /** The longest time a write waits for a free slot before it is refused. */
    static final Duration START_WAIT = Duration.ofSeconds(1);
    /**
     * The longest time the server waits for a write: the longest {@code on-write} timeout, plus the start wait, plus
     * the time to drain the output of a program that is stopped. The handler always completes before it.
     */
    static final Duration HANDLER_TIME = Duration.ofSeconds(59);
    /** The answer to a write that the program refused, or that could not run. */
    static final BACnetError REFUSED = new BACnetError(ErrorClass.DEVICE, ErrorCode.OPERATIONAL_PROBLEM);

    private final Sampler sampler;
    private final Consumer<String> out;
    private final IntFunction<Optional<BACnetServer>> servers;
    private final Semaphore slots;
    private final ExecutorService runs = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("bacnet-serve-on-write-", 0).factory());
    /** The objects whose last {@code on-write} run failed. */
    private final Set<Key> faulted = ConcurrentHashMap.newKeySet();
    /** The last program that a schedule started, for each object. */
    private final Map<Key, CompletableFuture<Void>> last = new ConcurrentHashMap<>();
    private final LongAdder started = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder busy = new LongAdder();
    private final boolean secure;
    private volatile Rules rules;

    /** An object of a device. */
    record Key(int device, ObjectIdentifier object) {
    }

    /** The configuration, and the first lock made from it. */
    private record Rules(ServeConfig config, WritePolicy requesters) {
    }

    /** The lists that say who receives the notifications. */
    private static final Map<ObjectType, Set<PropertyIdentifier>> RECIPIENTS = Map.of(
            ObjectType.NOTIFICATION_CLASS, Set.of(PropertyIdentifier.RECIPIENT_LIST),
            ObjectType.NOTIFICATION_FORWARDER, Set.of(PropertyIdentifier.RECIPIENT_LIST,
                    PropertyIdentifier.SUBSCRIBED_RECIPIENTS));

    /** What a client can change in a {@code writable} Schedule or Calendar. */
    private static final Map<ObjectType, Set<PropertyIdentifier>> SCHEDULES = Map.of(
            ObjectType.CALENDAR, Set.of(PropertyIdentifier.DATE_LIST),
            ObjectType.SCHEDULE, Set.of(PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.OUT_OF_SERVICE,
                    PropertyIdentifier.WEEKLY_SCHEDULE, PropertyIdentifier.EXCEPTION_SCHEDULE,
                    PropertyIdentifier.SCHEDULE_DEFAULT, PropertyIdentifier.EFFECTIVE_PERIOD,
                    PropertyIdentifier.LIST_OF_OBJECT_PROPERTY_REFERENCES, PropertyIdentifier.PRIORITY_FOR_WRITING));

    /** The types of the objects that the network can create. */
    private static final Set<ObjectType> CREATABLE = Set.of(ObjectType.ANALOG_VALUE, ObjectType.BINARY_VALUE,
            ObjectType.MULTI_STATE_VALUE);

    /**
     * Makes the writes of a configuration.
     *
     * @param config the configuration
     * @param sampler gives the environment of the programs and the limits
     * @param out receives the lines of the failures
     * @param servers the server of a device instance, or empty
     * @param secure whether the local network is BACnet/SC
     */
    Writes(ServeConfig config, Sampler sampler, Consumer<String> out, IntFunction<Optional<BACnetServer>> servers,
            boolean secure) {
        this.secure = secure;
        this.sampler = Objects.requireNonNull(sampler, "sampler");
        this.out = Objects.requireNonNull(out, "out");
        this.servers = Objects.requireNonNull(servers, "servers");
        this.slots = new Semaphore(config.bounds().scripts());
        config(config);
    }

    /**
     * Uses the rules of another configuration from now on.
     *
     * @param config the configuration
     */
    void config(ServeConfig config) {
        WritePolicy requesters;
        if (secure) {
            requesters = config.allowSecureConnect() ? w -> fromHub(config, w.peer()) : WritePolicy.denyAll();
        } else {
            requesters = config.allowFrom().isEmpty() ? WritePolicy.denyAll()
                    : WritePolicy.fromAddresses(new LinkedHashSet<>(config.allowFrom()));
        }
        rules = new Rules(config, requesters);
    }

    private static boolean fromHub(ServeConfig config, BACnetAddress peer) {
        return Peers.fromHub(peer, gatewayNetwork(config));
    }

    private static OptionalInt gatewayNetwork(ServeConfig config) {
        return config.gateway().map(g -> OptionalInt.of(g.network())).orElseGet(OptionalInt::empty);
    }

    /**
     * The write policy of a device: both locks.
     *
     * @param device the device instance
     * @return the policy
     */
    WritePolicy policy(int device) {
        return w -> permits(device, w);
    }

    /**
     * The write handler of a device: the {@code on-write} programs.
     *
     * @param device the device instance
     * @return the handler
     */
    WriteHandler handler(int device) {
        return w -> handle(device, w);
    }

    /**
     * Who may add and remove recipients, the dates of a calendar and the targets of a schedule: the same rule as for a
     * write of the whole list.
     *
     * @param device the device instance
     * @return the policy
     */
    ListElementPolicy lists(int device) {
        return c -> {
            ServeConfig config = rules.config();
            if (isConfiguration(c.object(), c.property())) {
                return allowed(config, config.allowFrom(), config.allowSecureConnect(), c.peer(),
                        requester(config, c.peer()))
                        && point(config, device, c.object()).filter(Point::writable).isPresent();
            }
            return isRecipients(c.object(), c.property()) && allowed(config, config.alarms().recipientsFrom(),
                    config.alarms().recipientsSecureConnect(), c.peer(), requester(config, c.peer()));
        };
    }

    /**
     * Who may write the content of a File object: a requester of {@code writes}, to a file that is {@code writable}.
     *
     * @param device the device instance
     * @return the policy
     */
    FileWritePolicy files(int device) {
        return w -> {
            ServeConfig config = rules.config();
            return allowed(config, config.allowFrom(), config.allowSecureConnect(), w.peer(),
                    address(w.optionalRequester()))
                    && point(config, device, w.file()).filter(Point::writable).isPresent();
        };
    }

    /**
     * Who may create and delete objects. The objects of the file stay: the network deletes only what it created.
     *
     * @param device the device instance
     * @return the policy
     */
    ObjectManagementPolicy management(int device) {
        return r -> {
            ServeConfig config = rules.config();
            ServeConfig.ObjectManagement m = config.management();
            if (!allowed(config, m.from(), m.secureConnect(), r.peer(), address(r.optionalRequester()))) {
                return false;
            }
            return switch (r) {
                case RemoteObjectManagement.Create c -> created(config, device).size() < m.maxObjects();
                case RemoteObjectManagement.Delete d -> point(config, device, d.object()).isEmpty();
            };
        };
    }

    /**
     * Who may disable the communication of a device and restart it. A request to activate changes is refused: nothing
     * of {@code serve} waits for it.
     *
     * @return the policy
     */
    DeviceControlPolicy control() {
        return r -> {
            ServeConfig config = rules.config();
            ServeConfig.DeviceControl c = config.control();
            return allowed(config, c.from(), c.secureConnect(), r.peer(), address(r.optionalRequester()))
                    && !(r instanceof RemoteDeviceControl.Reinitialize i
                    && i.state() == ReinitializedState.ACTIVATE_CHANGES);
        };
    }

    /** The objects that the network created in a device, and that are there now. */
    List<ObjectIdentifier> created(ServeConfig config, int device) {
        return servers.apply(device).map(s -> s.objects().stream().filter(o -> CREATABLE.contains(o.type())
                && point(config, device, o).isEmpty()).toList()).orElse(List.of());
    }

    private static InetAddress address(Optional<InetSocketAddress> requester) {
        return requester.map(InetSocketAddress::getAddress).orElse(null);
    }

    /**
     * Who may acknowledge the alarms.
     *
     * @return the policy
     */
    AlarmAcknowledgementPolicy acknowledgements() {
        return a -> {
            ServeConfig config = rules.config();
            return allowed(config, config.alarms().acknowledgeFrom(), config.alarms().acknowledgeSecureConnect(),
                    a.peer(), a.optionalRequester().map(InetSocketAddress::getAddress).orElse(null));
        };
    }

    private static boolean isRecipients(ObjectIdentifier object, PropertyReference property) {
        return property.arrayIndex().isEmpty()
                && RECIPIENTS.getOrDefault(object.type(), Set.of()).contains(property.property());
    }

    private static boolean isConfiguration(ObjectIdentifier object, PropertyReference property) {
        return SCHEDULES.getOrDefault(object.type(), Set.of()).contains(property.property());
    }

    private boolean allowed(ServeConfig config, List<InetAddress> from, boolean secureConnect, BACnetAddress peer,
            InetAddress requester) {
        return secure ? secureConnect && fromHub(config, peer) : requester != null && from.contains(requester);
    }

    /**
     * The IP address that a list change came from, as the server finds it for a write: a local peer, or, for a device
     * behind the gateway, a sender on the network of the gateway. {@code null} for every other peer: the address of a
     * router says nothing about the sender behind it.
     */
    private static InetAddress requester(ServeConfig config, BACnetAddress peer) {
        return Peers.address(peer, gatewayNetwork(config)).orElse(null);
    }

    private boolean permits(int device, RemoteWrite w) {
        Rules r = rules;
        if (isRecipients(w.object(), w.property())) {
            return allowed(r.config(), r.config().alarms().recipientsFrom(), r.config().alarms()
                    .recipientsSecureConnect(), w.peer(), w.optionalRequester().map(InetSocketAddress::getAddress)
                    .orElse(null));
        }
        if (!r.requesters().permits(w)) {
            return false;
        }
        Optional<Point> p = point(r.config(), device, w.object());
        if (w.property().property().equals(PropertyIdentifier.FILE_SIZE)) { // a shorter file: files() is asked too
            return p.filter(f -> f.file() && f.writable()).isPresent();
        }
        if (isConfiguration(w.object(), w.property())) { // the server asks again for each new target
            return p.filter(Point::writable).isPresent();
        }
        if (!w.property().property().equals(PropertyIdentifier.PRESENT_VALUE)
                || w.property().arrayIndex().isPresent()) {
            return false;
        }
        if (p.isEmpty()) { // an object that the network created is there to be written
            return r.config().management().permitted() && created(r.config(), device).contains(w.object());
        }
        if (!p.get().writable()) {
            return false;
        }
        int priority = w.optionalPriority().map(Priority::level).orElse(16);
        return p.get().priorities().isEmpty() || p.get().priorities().contains(priority);
    }

    private static Optional<Point> point(ServeConfig config, int device, ObjectIdentifier object) {
        return config.device(device).flatMap(d -> d.object(object));
    }

    private CompletionStage<Optional<BACnetError>> handle(int device, RemoteWrite w) {
        Optional<Point> p = point(rules.config(), device, w.object());
        if (p.isEmpty() || p.get().onWrite().isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        Point point = p.get();
        CompletableFuture<Optional<BACnetError>> outcome = new CompletableFuture<>();
        try {
            runs.execute(() -> outcome.complete(run(device, point, point.onWrite().get(), w)));
        } catch (RejectedExecutionException e) {
            outcome.complete(Optional.of(REFUSED));
        }
        return outcome;
    }

    /**
     * A schedule wrote an object: its {@code on-write} program carries it out. The value is there already, so nothing
     * is refused: the program waits for a free slot, and a failure sets Reliability. The programs of one object run one
     * after the other, in the order of the writes.
     *
     * @param device the device instance
     * @param w the write
     */
    void scheduled(int device, ScheduledWrite w) {
        Optional<Point> p = point(rules.config(), device, w.target().objectIdentifier());
        if (w.failure().isPresent() || p.isEmpty() || p.get().onWrite().isEmpty()) {
            return;
        }
        Point point = p.get();
        Key key = new Key(device, point.id());
        try {
            // The map keeps one finished future for each object with a program: it does not grow.
            last.compute(key, (k, before) -> (before == null ? CompletableFuture.<Void>completedFuture(null) : before)
                    .handleAsync((x, failure) -> {
                        follow(device, point, w);
                        return null;
                    }, runs));
        } catch (RejectedExecutionException e) {
            // serve stops
        }
    }

    private void follow(int device, Point p, ScheduledWrite w) {
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // serve stops
            return;
        }
        execute(device, p, p.onWrite().orElseThrow(), new Command(w.value(), w.priority().level(),
                Values.object(w.schedule()), w.time().toString()), true);
    }

    /** A write that a program carries out: from a client, or from a schedule. */
    private record Command(BACnetValue value, int priority, String source, String time) {
    }

    private Optional<BACnetError> run(int device, Point p, OnWrite onWrite, RemoteWrite w) {
        try {
            if (!slots.tryAcquire(START_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                busy.increment();
                out.accept("on-write: device " + device + ", " + Values.object(p.id()) + ": too many programs run "
                        + "at once; the write is refused");
                return Optional.of(REFUSED);
            }
        } catch (InterruptedException e) {
            return Optional.of(REFUSED);
        }
        return execute(device, p, onWrite, new Command(w.value(),
                w.optionalPriority().map(Priority::level).orElse(16), source(w), w.time().toString()),
                onWrite.keep());
    }

    /** Runs the program in a slot that the caller took, and gives the slot back. */
    private Optional<BACnetError> execute(int device, Point p, OnWrite onWrite, Command w, boolean keep) {
        try {
            started.increment();
            Scripts.Result r = Scripts.run(onWrite.argv(), environment(device, p, w), input(device, p, w),
                    onWrite.timeout(), sampler.bounds().outputBytes());
            Key key = new Key(device, p.id());
            if (r.ok()) {
                if (faulted.remove(key)) {
                    reliability(device, p.id(), Reading.NO_FAULT);
                    out.accept("on-write: device " + device + ", " + Values.object(p.id()) + ": no-fault-detected");
                }
                return Optional.empty();
            }
            failed.increment();
            faulted.add(key);
            reliability(device, p.id(), Reading.UNRELIABLE_OTHER);
            out.accept("on-write: device " + device + ", " + Values.object(p.id()) + ": "
                    + r.why(onWrite.timeout(), sampler.bounds().outputBytes()) + "; the write is "
                    + (keep ? "kept" : "refused"));
            return keep ? Optional.empty() : Optional.of(REFUSED);
        } catch (InterruptedException e) {
            return Optional.of(REFUSED);
        } finally {
            slots.release();
        }
    }

    private void reliability(int device, ObjectIdentifier object, int reliability) {
        servers.apply(device).ifPresent(s -> {
            try {
                s.setReliability(object, reliability);
            } catch (IllegalArgumentException e) {
                // The object went away in a reload.
            }
        });
    }

    private Map<String, String> environment(int device, Point p, Command w) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("BACNET_DEVICE", Integer.toString(device));
        env.put("BACNET_OBJECT", Values.object(p.id()));
        env.put("BACNET_PROPERTY", "present-value");
        env.put("BACNET_VALUE", Sampler.text(w.value()));
        env.put("BACNET_PRIORITY", Integer.toString(w.priority()));
        env.put("BACNET_SOURCE", w.source());
        return sampler.environment(env);
    }

    /** The JSON of the write, on the standard input of the program. */
    private static byte[] input(int device, Point p, Command w) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("device", device);
        doc.put("object", Values.object(p.id()));
        doc.put("property", "present-value");
        doc.put("value", new Json.Raw(BACnetJson.write(w.value())));
        doc.put("priority", w.priority());
        doc.put("source", w.source());
        doc.put("time", w.time());
        return (Json.write(doc, false) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String source(RemoteWrite w) {
        return w.optionalRequester().map(InetSocketAddress::getAddress).map(a -> a.getHostAddress())
                .orElse(w.peer().toString());
    }

    /** The {@code on-write} runs that started. */
    long started() {
        return started.sum();
    }

    /** The {@code on-write} runs that failed. */
    long failed() {
        return failed.sum();
    }

    /** The writes refused because every slot was busy. */
    long busy() {
        return busy.sum();
    }

    /** Stops the programs that run, and refuses the next writes. */
    @Override
    public void close() {
        runs.shutdownNow();
        try {
            if (!runs.awaitTermination(2, TimeUnit.SECONDS)) {
                out.accept("on-write: a program did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The objects of the configuration that have an {@code on-write} program, for the report. */
    static long programs(ServeConfig config) {
        return config.devices().stream().flatMap(d -> d.objects().stream()).filter(p -> p.onWrite().isPresent())
                .count();
    }
}
