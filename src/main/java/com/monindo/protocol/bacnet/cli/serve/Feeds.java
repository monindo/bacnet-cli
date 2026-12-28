package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Threads;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.cli.sim.AnalogSteps;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.type.ExtendedNotificationParameter;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * The sources of {@code serve} while it runs. One timer thread starts each run at its period; the run itself takes
 * one of the slots ({@code limits.scripts}). A run that is still busy at the next period is not started twice: the
 * period is skipped and counted. A failure keeps the last value and sets Reliability; the next good value clears it.
 * A change of Reliability writes one line, with the cause; a run that gives the same Reliability writes nothing.
 *
 * <p>Standard input gives the values of the {@code stdin} sources: one JSON object per line, at most
 * {@code limits.stdin-lines-per-second}; the extra lines are dropped and counted. Thread-safe.
 */
final class Feeds implements AutoCloseable {

    /** The range of an analog input with a generator and no {@code min} and {@code max}. */
    static final double GENERATOR_MIN = 0;
    /** The range of an analog input with a generator and no {@code min} and {@code max}. */
    static final double GENERATOR_MAX = 100;
    /** The keys of a line of standard input. */
    private static final Set<String> STDIN_KEYS = Set.of("device", "object", "value", "reliability");
    /** The keys of a line that issues an alert. */
    private static final Set<String> ALERT_KEYS = Set.of("alert", "device", "object", "type", "values");
    /** The most values of one alert. */
    private static final int MAX_ALERT_VALUES = 64;
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final Sampler sampler;
    private final Consumer<String> out;
    private final IntFunction<Optional<BACnetServer>> servers;
    private final Semaphore slots;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Threads.daemon("bacnet-serve-timer"));
    private final ExecutorService work = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("bacnet-serve-source-", 0).factory());
    private final Map<Writes.Key, Job> jobs = new ConcurrentHashMap<>();
    private final Map<Integer, Counts> counts = new ConcurrentHashMap<>();
    private final LongAdder skipped = new LongAdder();
    private final LongAdder stdinLines = new LongAdder();
    private final LongAdder stdinDropped = new LongAdder();
    private final LongAdder stdinRefused = new LongAdder();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Thread stdinThread;
    private volatile ServeConfig config;
    /** The outputs that take the value of an object as their feedback. */
    private volatile Map<Writes.Key, List<ObjectIdentifier>> feedback = Map.of();

    /** The runs and failures of the sources of one device. */
    record Counts(LongAdder runs, LongAdder failures) {
        Counts() {
            this(new LongAdder(), new LongAdder());
        }
    }

    /** The source of one object, while it runs. */
    private static final class Job {
        final Device device;
        final Point point;
        final Shape shape;
        final AtomicBoolean running = new AtomicBoolean();
        volatile boolean stopped;
        volatile ScheduledFuture<?> future;
        /** The Reliability that the last run gave; written by one run at a time. */
        int reliability = Reading.NO_FAULT;

        Job(Device device, Point point) {
            this.device = device;
            this.point = point;
            this.shape = Shape.of(point);
        }

        Writes.Key key() {
            return new Writes.Key(device.instance(), point.id());
        }
    }

    /**
     * Makes the sources, stopped.
     *
     * @param sampler runs one source once
     * @param out receives the lines
     * @param servers the server of a device instance, or empty
     */
    Feeds(Sampler sampler, Consumer<String> out, IntFunction<Optional<BACnetServer>> servers) {
        this.sampler = Objects.requireNonNull(sampler, "sampler");
        this.out = Objects.requireNonNull(out, "out");
        this.servers = Objects.requireNonNull(servers, "servers");
        this.slots = new Semaphore(sampler.bounds().scripts());
    }

    /**
     * Uses another configuration from now on, for the feedback of the outputs and for the alerts.
     *
     * @param next the configuration
     */
    void config(ServeConfig next) {
        Map<Writes.Key, List<ObjectIdentifier>> outputs = new HashMap<>();
        for (Device d : next.devices()) {
            for (Point p : d.objects()) {
                if (p.event().orElse(null) instanceof EventSpec.Alarm a && a.rule() instanceof EventSpec.Feedback f) {
                    outputs.computeIfAbsent(new Writes.Key(d.instance(), f.object()), k -> new ArrayList<>())
                            .add(p.id());
                }
            }
        }
        feedback = outputs;
        config = next;
    }

    /**
     * Starts the source of an object: nothing for a {@code static} source or an object without a source.
     *
     * @param device the device
     * @param p the object
     */
    void start(Device device, Point p) {
        if (p.source().isEmpty() || closed.get()) {
            return;
        }
        Job job = new Job(device, p);
        counts.computeIfAbsent(device.instance(), k -> new Counts());
        switch (p.source().get()) {
            case ServeConfig.Static s -> {
                return;
            }
            case ServeConfig.Stdin s -> jobs.put(job.key(), job);
            case ServeConfig.Gen g -> {
                jobs.put(job.key(), job);
                AnalogSteps steps = new AnalogSteps(g.generator(), g.seed());
                double min = p.min().map(Float::doubleValue).orElse(GENERATOR_MIN);
                double max = p.max().map(Float::doubleValue).orElse(GENERATOR_MAX);
                double start = ServedObjects.first(device, p).filter(BACnetValue.Real.class::isInstance)
                        .map(v -> (double) ((BACnetValue.Real) v).value()).orElse(min);
                steps.add(min, max, start, v -> server(job).ifPresent(s -> s.updatePresentValue(p.id(),
                        new BACnetValue.Real((float) v))));
                long period = g.every().toMillis();
                job.future = timer.scheduleAtFixedRate(() -> {
                    if (!job.stopped) {
                        steps.step();
                    }
                }, period, period, TimeUnit.MILLISECONDS);
            }
            default -> {
                jobs.put(job.key(), job);
                long period = every(p.source().get()).toMillis();
                job.future = timer.scheduleAtFixedRate(() -> trigger(job), 0, period, TimeUnit.MILLISECONDS);
            }
        }
    }

    private static java.time.Duration every(ServeConfig.Source s) {
        return switch (s) {
            case ServeConfig.Exec e -> e.every();
            case ServeConfig.FileRead f -> f.every();
            case ServeConfig.Http h -> h.every();
            case ServeConfig.Gen g -> g.every();
            default -> throw new IllegalArgumentException("not a periodic source");
        };
    }

    /**
     * Stops the source of an object. A run that is busy ends, and its result is dropped.
     *
     * @param device the device instance
     * @param object the object
     */
    void stop(int device, ObjectIdentifier object) {
        Job job = jobs.remove(new Writes.Key(device, object));
        if (job != null) {
            job.stopped = true;
            ScheduledFuture<?> f = job.future;
            if (f != null) {
                f.cancel(false);
            }
        }
    }

    private Optional<BACnetServer> server(Job job) {
        return servers.apply(job.device.instance());
    }

    private void trigger(Job job) {
        if (job.stopped) {
            return;
        }
        if (!job.running.compareAndSet(false, true)) {
            skipped.increment();
            return;
        }
        try {
            work.execute(() -> {
                try {
                    slots.acquire();
                    try {
                        Optional<Reading> r = sampler.sample(job.device, job.point);
                        if (r.isPresent() && !job.stopped) {
                            apply(job, r.get());
                        }
                    } finally {
                        slots.release();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    job.running.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            job.running.set(false);
        }
    }

    /** Puts a reading on the object: the value when there is one and it is in range, then Reliability. */
    private void apply(Job job, Reading reading) {
        Counts c = counts.computeIfAbsent(job.device.instance(), k -> new Counts());
        c.runs().increment();
        Point p = job.point;
        int reliability = reading.reliability();
        String why = reading.why();
        Optional<BACnetServer> server = server(job);
        if (reading.value().isPresent() && server.isPresent()) {
            BACnetValue v = reading.value().get();
            if (v instanceof BACnetValue.Real r && p.min().isPresent() && r.value() > p.max().orElseThrow()) {
                reliability = Reading.OVER_RANGE;
                why = "the value " + r.value() + " is over the maximum " + p.max().get();
            } else if (v instanceof BACnetValue.Real r && p.min().isPresent() && r.value() < p.min().get()) {
                reliability = Reading.UNDER_RANGE;
                why = "the value " + r.value() + " is under the minimum " + p.min().get();
            } else {
                try {
                    server.get().updatePresentValue(p.id(), v);
                    for (ObjectIdentifier output : feedback.getOrDefault(job.key(), List.of())) {
                        feedback(server.get(), output, v);
                    }
                } catch (IllegalArgumentException | IllegalStateException e) {
                    reliability = Reading.UNRELIABLE_OTHER;
                    why = "the object does not take the value " + Sampler.text(v);
                }
            }
        }
        if (reliability != Reading.NO_FAULT) {
            c.failures().increment();
        }
        synchronized (job) {
            if (reliability == job.reliability) {
                return;
            }
            job.reliability = reliability;
            int set = reliability;
            server.ifPresent(s -> {
                try {
                    s.setReliability(p.id(), set);
                } catch (IllegalArgumentException e) {
                    // The object went away in a reload.
                }
            });
            out.accept("source: device " + job.device.instance() + ", " + Values.object(p.id()) + ": "
                    + PointValues.name(reliability) + (why.isEmpty() ? "" : ": " + Text.oneLine(why)));
        }
    }

    private static void feedback(BACnetServer server, ObjectIdentifier output, BACnetValue value) {
        try {
            server.updateFeedbackValue(output, value);
        } catch (IllegalArgumentException e) {
            // The object went away in a reload.
        }
    }

    /**
     * Reads standard input on its own thread until its end, for the {@code stdin} sources and the alerts. Nothing is
     * read when no object has a {@code stdin} source and no object issues alerts.
     *
     * @param in the standard input
     * @param config the configuration
     */
    void readStdin(InputStream in, ServeConfig config) {
        boolean any = config.devices().stream().flatMap(d -> d.objects().stream())
                .anyMatch(p -> p.source().filter(ServeConfig.Stdin.class::isInstance).isPresent()
                        || p.event().orElse(null) instanceof EventSpec.Alerts);
        if (!any) {
            return;
        }
        Thread t = Thread.ofVirtual().name("bacnet-serve-stdin").unstarted(() -> stdin(in, config));
        stdinThread = t;
        t.start();
    }

    private void stdin(InputStream raw, ServeConfig first) {
        InputStream in = new BufferedInputStream(raw);
        int limit = sampler.bounds().stdinLinesPerSecond();
        long window = System.nanoTime();
        int inWindow = 0;
        boolean dropping = false;
        long number = 0;
        try {
            while (!closed.get()) {
                Optional<byte[]> line = line(in);
                if (line.isEmpty()) {
                    break;
                }
                number++;
                stdinLines.increment();
                long now = System.nanoTime();
                if (now - window >= SECOND) {
                    window = now;
                    inWindow = 0;
                    dropping = false;
                }
                if (++inWindow > limit) {
                    stdinDropped.increment();
                    if (!dropping) {
                        dropping = true;
                        out.accept("stdin: more than " + limit + " lines in one second; the extra lines are dropped");
                    }
                    continue;
                }
                byte[] bytes = line.get();
                if (bytes.length > com.monindo.protocol.bacnet.cli.config.Limits.MAX_SERVE_STDIN_LINE) {
                    refused(number, "the line is longer than "
                            + com.monindo.protocol.bacnet.cli.config.Limits.MAX_SERVE_STDIN_LINE + " bytes");
                    continue;
                }
                String text = new String(bytes, StandardCharsets.UTF_8).strip();
                if (!text.isEmpty()) {
                    stdinLine(number, text, first);
                }
            }
            if (!closed.get()) {
                out.accept("stdin: end of input; the values stay");
            }
        } catch (IOException e) {
            if (!closed.get()) {
                out.accept("stdin: cannot be read: " + Text.oneLine(String.valueOf(e.getMessage())));
            }
        }
    }

    /**
     * One line, without its end; a line longer than the limit is read to its end and given as one byte more than the
     * limit, so that it is refused without holding it all.
     */
    private static Optional<byte[]> line(InputStream in) throws IOException {
        int max = com.monindo.protocol.bacnet.cli.config.Limits.MAX_SERVE_STDIN_LINE;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) >= 0) {
            any = true;
            if (c == '\n') {
                return Optional.of(b.toByteArray());
            }
            if (b.size() <= max) {
                b.write(c);
            }
        }
        return any ? Optional.of(b.toByteArray()) : Optional.empty();
    }

    private void stdinLine(long number, String text, ServeConfig config) {
        Map<String, Object> m;
        try {
            m = JsonReader.readObject(text, JsonReader.Limits.DEFAULT);
        } catch (JsonException e) {
            refused(number, "not a JSON object");
            return;
        }
        boolean alert = m.containsKey("alert");
        for (String k : m.keySet()) {
            if (!(alert ? ALERT_KEYS : STDIN_KEYS).contains(k)) {
                refused(number, "unknown key '" + Text.escape(k) + "'");
                return;
            }
        }
        int device;
        if (m.get("device") == null) {
            if (config.devices().size() != 1) {
                refused(number, "give 'device': serve publishes more than one device");
                return;
            }
            device = config.devices().get(0).instance();
        } else if (m.get("device") instanceof Long n && n >= 0 && n <= 4_194_302) {
            device = n.intValue();
        } else {
            refused(number, "'device' is not a device instance");
            return;
        }
        if (alert) {
            alert(number, device, m);
            return;
        }
        if (!(m.get("object") instanceof String name)) {
            refused(number, "give 'object': an identifier such as analog-input,1, or a name");
            return;
        }
        Optional<Job> job = job(device, name);
        if (job.isEmpty()) {
            refused(number, "device " + device + " has no object '" + Text.escape(name) + "' with a stdin source");
            return;
        }
        Reading r = PointValues.json(job.get().shape, m, 1, 0);
        if (!job.get().stopped) {
            apply(job.get(), r);
        }
    }

    /** A line that issues an alert: {@code {"alert": "ae:1", "type": 12, "object": "ai:1", "values": [3, "text"]}}. */
    private void alert(long number, int device, Map<String, Object> m) {
        Optional<Point> enrollment = point(device, m.get("alert"))
                .filter(p -> p.event().orElse(null) instanceof EventSpec.Alerts);
        Optional<BACnetServer> server = servers.apply(device);
        if (enrollment.isEmpty() || server.isEmpty()) {
            refused(number, "'alert' is not an alert enrollment of device " + device);
            return;
        }
        if (!(m.get("type") instanceof Long type) || type < 0 || type > 0xFFFF_FFFFL) {
            refused(number, "give 'type': the number of this kind of alert, 0 to 4294967295");
            return;
        }
        ObjectIdentifier about = server.get().objects().get(0); // the Device object
        if (m.get("object") != null) {
            Optional<Point> object = point(device, m.get("object"));
            if (object.isEmpty()) {
                refused(number, "'object' is not an object of device " + device);
                return;
            }
            about = object.get().id();
        }
        List<ExtendedNotificationParameter> values = new ArrayList<>();
        if (m.get("values") != null) {
            if (!(m.get("values") instanceof List<?> l) || l.size() > MAX_ALERT_VALUES) {
                refused(number, "'values' is not a list of at most " + MAX_ALERT_VALUES + " values");
                return;
            }
            for (Object v : l) {
                Optional<ExtendedNotificationParameter> parameter = parameter(v);
                if (parameter.isEmpty()) {
                    refused(number, "'values': give numbers, texts, true or false");
                    return;
                }
                values.add(parameter.get());
            }
        }
        try {
            boolean sent = server.get().issueAlert(enrollment.get().id(), about, type, values);
            out.accept("alert: device " + device + ", " + Values.object(enrollment.get().id()) + ": type " + type
                    + (sent ? "" : ": not sent, Event_Detection_Enable is false"));
        } catch (IllegalArgumentException e) {
            refused(number, Text.oneLine(e.getMessage()));
        }
    }

    private static Optional<ExtendedNotificationParameter> parameter(Object v) {
        return Optional.ofNullable(switch (v) {
            case Boolean b -> new ExtendedNotificationParameter.OfBoolean(b);
            case String s -> new ExtendedNotificationParameter.OfCharacterString(BACnetValue.CharacterString.of(s));
            case Long n when n >= 0 && n <= 0xFFFF_FFFFL -> new ExtendedNotificationParameter.OfUnsigned(n);
            case Long n when n >= Integer.MIN_VALUE && n < 0 -> new ExtendedNotificationParameter.OfInteger(n);
            case BigDecimal d when Double.isFinite(d.doubleValue()) -> new ExtendedNotificationParameter.OfDouble(
                    d.doubleValue());
            case null, default -> null;
        });
    }

    /** An object of the configuration, by its identifier or its name. */
    private Optional<Point> point(int device, Object text) {
        if (!(text instanceof String name)) {
            return Optional.empty();
        }
        Optional<Device> d = config.device(device);
        Optional<ObjectIdentifier> id;
        try {
            id = Optional.of(ObjectNames.identifier(name));
        } catch (CliException e) { // not an object identifier: an object name
            id = Optional.empty();
        }
        Optional<Point> p = id.flatMap(i -> d.flatMap(x -> x.object(i)));
        return p.isPresent() ? p : d.flatMap(x -> x.objects().stream().filter(o -> o.name().equals(name)).findFirst());
    }

    private Optional<Job> job(int device, String name) {
        Optional<ObjectIdentifier> id;
        try {
            id = Optional.of(ObjectNames.identifier(name));
        } catch (CliException e) { // not an object identifier: a point name
            id = Optional.empty();
        }
        Optional<Job> j = id.map(i -> jobs.get(new Writes.Key(device, i)));
        if (j.isEmpty()) {
            j = jobs.values().stream().filter(x -> x.device.instance() == device && x.point.name().equals(name))
                    .findFirst();
        }
        return j.filter(x -> x.point.source().filter(ServeConfig.Stdin.class::isInstance).isPresent());
    }

    private void refused(long number, String why) {
        stdinRefused.increment();
        out.accept("stdin: line " + number + " is refused: " + why);
    }

    /** The runs and failures of each device. */
    Map<Integer, Counts> counts() {
        return Map.copyOf(counts);
    }

    /** The objects of a device whose source gives a fault now. */
    long inFault(int device) {
        return jobs.values().stream().filter(j -> j.device.instance() == device).filter(j -> {
            synchronized (j) {
                return j.reliability != Reading.NO_FAULT;
            }
        }).count();
    }

    /** The periods skipped because the run before was still busy. */
    long skipped() {
        return skipped.sum();
    }

    /** The lines of standard input: read, dropped over the rate, refused. */
    List<Long> stdin() {
        return List.of(stdinLines.sum(), stdinDropped.sum(), stdinRefused.sum());
    }

    /** Stops the timer and every run. Standard input is no longer read. Idempotent. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        jobs.values().forEach(j -> j.stopped = true);
        timer.shutdownNow();
        work.shutdownNow();
        Thread t = stdinThread;
        if (t != null) {
            t.interrupt();
        }
        try {
            timer.awaitTermination(1, TimeUnit.SECONDS);
            work.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
