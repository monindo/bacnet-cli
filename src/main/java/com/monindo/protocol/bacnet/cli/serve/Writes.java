package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.OnWrite;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.RemoteWrite;
import com.monindo.protocol.bacnet.server.WriteHandler;
import com.monindo.protocol.bacnet.server.WritePolicy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * Present_Value. Then the {@code on-write} program of the object runs, and the server waits for it before it answers.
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

    /**
     * Whether a peer is a node of the BACnet/SC network of {@code serve}. A device behind the gateway sees such a node
     * on the network of the gateway. A device on another network, behind a router, is not a node of the hub.
     */
    private static boolean fromHub(ServeConfig config, BACnetAddress peer) {
        return config.gateway().map(g -> peer.network() == g.network())
                .orElseGet(() -> peer.isSecureConnect() && !peer.isRemote());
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

    private boolean permits(int device, RemoteWrite w) {
        Rules r = rules;
        if (!r.requesters().permits(w)) {
            return false;
        }
        Optional<Point> p = point(r.config(), device, w.object());
        if (p.isEmpty() || !p.get().writable()
                || !w.property().property().equals(PropertyIdentifier.PRESENT_VALUE)
                || w.property().arrayIndex().isPresent()) {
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
                    + (onWrite.keep() ? "kept" : "refused"));
            return onWrite.keep() ? Optional.empty() : Optional.of(REFUSED);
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

    private Map<String, String> environment(int device, Point p, RemoteWrite w) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("BACNET_DEVICE", Integer.toString(device));
        env.put("BACNET_OBJECT", Values.object(p.id()));
        env.put("BACNET_PROPERTY", "present-value");
        env.put("BACNET_VALUE", Sampler.text(w.value()));
        env.put("BACNET_PRIORITY", Integer.toString(w.optionalPriority().map(Priority::level).orElse(16)));
        env.put("BACNET_SOURCE", source(w));
        return sampler.environment(env);
    }

    /** The JSON of the write, on the standard input of the program. */
    private static byte[] input(int device, Point p, RemoteWrite w) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("device", device);
        doc.put("object", Values.object(p.id()));
        doc.put("property", "present-value");
        doc.put("value", new Json.Raw(BACnetJson.write(w.value())));
        doc.put("priority", w.optionalPriority().map(Priority::level).orElse(16));
        doc.put("source", source(w));
        doc.put("time", w.time().toString());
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
