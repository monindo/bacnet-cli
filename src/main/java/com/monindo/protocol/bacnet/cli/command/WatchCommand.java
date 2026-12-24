package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet watch}: one line for each change of a value, by COV or by polling. */
@Command(name = "watch", description = "Follow the value of objects: one line for each change, from a COV "
        + "subscription, or from reads at intervals when the device refuses COV. Stops after --duration, or with "
        + "Ctrl+C.")
public final class WatchCommand extends BaseCommand {

    /** The schema of each JSON line. */
    public static final String SCHEMA = "bacnet-cli/watch/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSONL,
            OutputFormat.CSV);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1..*", arity = "1..*", paramLabel = "OBJECT",
            description = "The objects, at most 256: analog-input,1, ai:1, AI1 or a name.")
    private List<String> objects = new ArrayList<>();

    @Option(names = "--property", paramLabel = "PROPERTY",
            description = "The property to follow. Default: present-value.")
    private String property;

    @Option(names = "--poll", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "The interval of the reads when the device refuses COV, 1s to 1d. Default: 10s.")
    private Duration poll;

    @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "Stop after this time, 1s to 30d. Default: until Ctrl+C.")
    private Duration duration;

    @Option(names = "--count", paramLabel = "N",
            description = "Stop after N values, 1 to 1000000. Default: no limit.")
    private Integer count;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public WatchCommand(Context context) {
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

    /** The end of the watch: the last monitor ends, or {@code --count} values are printed. */
    private static final class Finish {
        private final CountDownLatch latch = new CountDownLatch(1);
        private final Object lock = new Object();
        private final int max;
        private int printed;

        /**
         * Makes the end.
         *
         * @param max the most values, or {@code Integer.MAX_VALUE}
         */
        Finish(int max) {
            this.max = max;
        }

        /** Counted down at the end. */
        CountDownLatch latch() {
            return latch;
        }

        /** Prints one value under the lock of the count, unless the count is reached. */
        void value(Runnable print) {
            synchronized (lock) {
                if (printed >= max) {
                    return;
                }
                print.run();
                printed++;
                if (printed >= max) {
                    latch.countDown();
                }
            }
        }
    }

    /** The subscriber of one object: writes a line for each update. */
    private final class Printer implements Flow.Subscriber<ValueUpdate> {
        private final OutputFormat format;
        private final Values.Labels labels;
        private final CountDownLatch done;
        private final Finish finish;
        private final AtomicReference<Throwable> failure;
        private Flow.Subscription subscription;

        Printer(OutputFormat format, Values.Labels labels, CountDownLatch done, Finish finish,
                AtomicReference<Throwable> failure) {
            this.format = format;
            this.labels = labels;
            this.done = done;
            this.finish = finish;
            this.failure = failure;
        }

        @Override
        public synchronized void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(ValueUpdate u) {
            finish.value(() -> line(format, u, labels));
        }

        @Override
        public void onError(Throwable t) {
            failure.compareAndSet(null, t);
            context.diagnostic("bacnet: watch stopped: " + Text.oneLine(String.valueOf(t.getMessage())));
            ended();
        }

        @Override
        public void onComplete() {
            ended();
        }

        private void ended() {
            done.countDown();
            if (done.getCount() == 0) {
                finish.latch().countDown();
            }
        }

        synchronized void cancel() {
            if (subscription != null) {
                subscription.cancel();
            }
        }
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("watch", OUTPUTS);
        if (objects.size() > Limits.MAX_WATCHED) {
            throw new CliException(ExitCode.USAGE, "at most " + Limits.MAX_WATCHED + " objects in one watch");
        }
        Duration interval = poll == null ? Limits.POLL : poll;
        if (!Durations.within(interval, Limits.MIN_POLL, Limits.MAX_POLL)) {
            throw new CliException(ExitCode.USAGE, "--poll: must be 1s to 1d");
        }
        if (duration != null && !Durations.within(duration, Limits.MIN_WATCH, Limits.MAX_WATCH)) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
        }
        if (count != null && (count < 1 || count > Limits.MAX_WATCH_COUNT)) {
            throw new CliException(ExitCode.USAGE, "--count: must be 1 to " + Limits.MAX_WATCH_COUNT);
        }
        PropertyIdentifier p = property == null ? PropertyIdentifier.PRESENT_VALUE : PropertyNames.parse(property);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectResolver resolver = new ObjectResolver(context);
        LinkedHashSet<ObjectIdentifier> ids = new LinkedHashSet<>();
        for (String o : objects) {
            ids.add(resolver.resolve(dev, o, false));
        }
        Map<ObjectIdentifier, Values.Labels> labels = format == OutputFormat.TABLE
                ? Reads.labels(context, dev, ids) : Map.of();
        if (format == OutputFormat.CSV) {
            context.print(Csv.line(List.of("time", "device", "object", "property", "value", "error", "source")));
        }
        CountDownLatch done = new CountDownLatch(ids.size());
        Finish finish = new Finish(count == null ? Integer.MAX_VALUE : count);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Printer> printers = new ArrayList<>();
        MonitorOptions options = MonitorOptions.defaults().pollInterval(interval);
        context.note("watching " + ids.size() + " object" + (ids.size() == 1 ? "" : "s") + " of device "
                + dev.instance() + (duration == null ? "" : " for " + Durations.format(duration))
                + (count == null ? "" : ", at most " + count + " value" + (count == 1 ? "" : "s"))
                + (duration == null && count == null ? "; stop with Ctrl+C" : ""));
        for (ObjectIdentifier o : ids) {
            Printer printer = new Printer(format, labels.getOrDefault(o, Values.Labels.NONE), done, finish, failure);
            printers.add(printer);
            session.client().monitor(dev, o, PropertyReference.of(p), options).subscribe(printer);
        }
        try {
            if (duration == null) {
                finish.latch().await();
            } else {
                if (!finish.latch().await(duration.toMillis(), TimeUnit.MILLISECONDS)) {
                    context.trace("the watch of " + duration + " is over");
                }
            }
        } finally {
            printers.forEach(Printer::cancel);
        }
        Throwable t = failure.get();
        if (t != null && done.getCount() == 0) {
            if (t instanceof BACnetException e) {
                throw e;
            }
            throw new CliException(ExitCode.INTERNAL, "watch failed: " + Text.oneLine(String.valueOf(t.getMessage())));
        }
        return t == null ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    private void line(OutputFormat format, ValueUpdate u, Values.Labels labels) {
        String source = u.source().name().toLowerCase(Locale.ROOT);
        switch (format) {
            case JSONL -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("schema", SCHEMA);
                m.put("time", u.receivedAt().toString());
                m.put("device", u.device().instance());
                m.put("object", Values.object(u.object()));
                m.put("property", u.property().property().name());
                m.put("value", u.value().map(Values::json).orElse(null));
                m.put("error", u.failure().map(WatchCommand::failure).orElse(null));
                m.put("source", source);
                context.println(Json.write(m, false));
            }
            case CSV -> context.print(Csv.line(Arrays.asList(u.receivedAt().toString(), u.device().instance(),
                    Values.object(u.object()), u.property().property().name(),
                    u.value().map(Values::plain).map(Text::escape).orElse(null),
                    u.failure().map(WatchCommand::failureText).orElse(null), source)));
            default -> context.println(String.join("  ", u.receivedAt().toString(), Values.object(u.object()),
                    u.property().property().name(), Text.escape(u.value()
                            .map(v -> Values.display(u.object().type(), u.property().property(), v, labels))
                            .orElseGet(() -> "error " + failureText(u.failure().orElseThrow()))), source));
        }
    }

    private static Object failure(BACnetException e) {
        if (e instanceof BACnetErrorException err) {
            return Reads.error(err.error());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", e.getClass().getSimpleName().replace("BACnet", "").replace("Exception", "")
                .toLowerCase(Locale.ROOT));
        return m;
    }

    private static String failureText(BACnetException e) {
        if (e instanceof BACnetErrorException err) {
            return Reads.errorText(err.error());
        }
        return e.getClass().getSimpleName().replace("BACnet", "").replace("Exception", "").toLowerCase(Locale.ROOT);
    }
}
