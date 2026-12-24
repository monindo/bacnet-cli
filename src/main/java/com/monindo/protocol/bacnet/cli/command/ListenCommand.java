package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.client.EventNotification;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;

/** {@code bacnet listen}: the event notifications that devices send to this computer. */
@Command(name = "listen", description = "Receive the alarm and event notifications that devices send to this "
        + "computer: one line for each. A device sends them only when the Recipient_List of a Notification Class "
        + "names this computer (see bacnet recipients). The command changes nothing; it acknowledges confirmed "
        + "notifications on the network. Stops after --duration or --count, or with Ctrl+C.")
public final class ListenCommand extends BaseCommand {

    /** The schema of each JSON line. */
    public static final String SCHEMA = "bacnet-cli/listen/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSONL);
    private static final Duration DEFAULT_DURATION = Duration.ofSeconds(60);
    private static final Duration MAX_DURATION = Duration.ofDays(1);

    @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "Stop after this time, 1s to 1d. Default: 60s.")
    private Duration duration;

    @Option(names = "--count", paramLabel = "N",
            description = "Stop after N notifications, 1 to 1000000. Default: no limit.")
    private Integer count;

    @Option(names = "--device", paramLabel = "DEVICE",
            description = "Show only the notifications of this device: an instance, @Name or an alias.")
    private String device;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ListenCommand(Context context) {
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
        OutputFormat format = context.format("listen", OUTPUTS);
        Duration time = duration == null ? DEFAULT_DURATION : duration;
        if (time.compareTo(Limits.MIN_WATCH) < 0 || time.compareTo(MAX_DURATION) > 0) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 1d");
        }
        if (count != null && (count < 1 || count > Limits.MAX_WATCH_COUNT)) {
            throw new CliException(ExitCode.USAGE, "--count: must be 1 to " + Limits.MAX_WATCH_COUNT);
        }
        Session session = context.session();
        DeviceIdentifier only = device == null ? null
                : new Devices(context).resolve(device, false, remote.remote()).device();
        Printer printer = new Printer(format, only, count == null ? Integer.MAX_VALUE : count);
        session.client().eventNotifications().subscribe(printer);
        context.note("listening for " + Durations.format(time)
                + (count == null ? "" : ", at most " + count + " notification" + (count == 1 ? "" : "s")));
        try {
            if (!printer.done.await(time.toMillis(), TimeUnit.MILLISECONDS)) {
                context.trace("the listening of " + time + " is over");
            }
        } finally {
            printer.cancel();
        }
        Throwable t = printer.failure.get();
        if (t != null) {
            throw new CliException(ExitCode.INTERNAL, "listen failed: " + Text.oneLine(String.valueOf(t.getMessage())));
        }
        if (printer.printed.get() == 0) {
            context.note("note: no notification arrived");
        }
        return ExitCode.SUCCESS.code();
    }

    private final class Printer implements Flow.Subscriber<EventNotification> {
        private final OutputFormat format;
        private final DeviceIdentifier only;
        private final int max;
        private final CountDownLatch done = new CountDownLatch(1);
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger printed = new AtomicInteger();
        private Flow.Subscription subscription;

        Printer(OutputFormat format, DeviceIdentifier only, int max) {
            this.format = format;
            this.only = only;
            this.max = max;
        }

        @Override
        public synchronized void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public synchronized void onNext(EventNotification n) {
            if (printed.get() >= max || (only != null && !only.equals(n.initiatingDevice()))) {
                return;
            }
            line(format, n);
            int total = printed.incrementAndGet();
            if (total >= max) {
                done.countDown();
            }
        }

        @Override
        public void onError(Throwable t) {
            failure.compareAndSet(null, t);
            done.countDown();
        }

        @Override
        public void onComplete() {
            done.countDown();
        }

        synchronized void cancel() {
            if (subscription != null) {
                subscription.cancel();
            }
        }
    }

    private void line(OutputFormat format, EventNotification n) {
        String from = n.fromState() == null ? null : n.fromState().name();
        String text = n.messageText();
        if (format == OutputFormat.JSONL) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("schema", SCHEMA);
            m.put("time", context.host().clock().instant().toString());
            m.put("device", n.initiatingDevice().instance());
            m.put("object", Values.object(n.eventObject()));
            m.put("notifyType", n.notifyType().name());
            m.put("eventType", n.eventType().name());
            m.put("fromState", from);
            m.put("toState", n.toState().name());
            m.put("eventTime", Times.timeStamp(n.timeStamp()));
            m.put("notificationClass", n.notificationClass());
            m.put("priority", n.priority());
            m.put("processId", n.processIdentifier());
            m.put("confirmed", n.confirmed());
            m.put("ackRequired", n.ackRequired());
            m.put("message", text);
            m.put("eventValues", n.eventValues().stream().map(Values::json).toList());
            context.println(Json.write(m, false));
            return;
        }
        String states = (from == null ? "" : from + " -> ") + n.toState().name();
        context.println(String.join("  ", context.host().clock().instant().toString(),
                "device " + n.initiatingDevice().instance(), Values.object(n.eventObject()), n.notifyType().name(),
                states, n.eventType().name(), "priority " + n.priority(),
                Boolean.TRUE.equals(n.ackRequired()) ? "to acknowledge" : "-",
                text == null ? "" : Text.escape(text)));
    }
}
