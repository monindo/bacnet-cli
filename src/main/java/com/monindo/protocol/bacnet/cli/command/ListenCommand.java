package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.client.EventNotification;
import com.monindo.protocol.bacnet.client.ReceivedMessage;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.TextMessageClass;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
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
        + "names this computer (see bacnet recipients). With --messages, also the text messages, vendor "
        + "services, channel group writes, requests for an identity and audit notifications. The command changes "
        + "nothing; it acknowledges confirmed "
        + "notifications on the network. Stops after --duration or --count, or with Ctrl+C.")
public final class ListenCommand extends BaseCommand {

    /** The schema of each JSON line. */
    public static final String SCHEMA = "bacnet-cli/listen/1";

    /** The schema of the JSON line of a message, with {@code --messages}. */
    public static final String MESSAGE_SCHEMA = "bacnet-cli/listen-message/1";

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

    @Option(names = "--messages", description = "Also show the other messages that devices send: text messages, vendor "
            + "services, WriteGroup, Who-Am-I, You-Are and audit notifications. Each one is a JSON line with the "
            + "schema bacnet-cli/listen-message/1. It does not go with --device: a message has only an address.")
    private boolean messages;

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
        if (messages && device != null) {
            throw new CliException(ExitCode.USAGE, "--messages does not go with --device");
        }
        Session session = context.session();
        DeviceIdentifier only = device == null ? null
                : new Devices(context).resolve(device, false, remote.remote()).device();
        Printer printer = new Printer(format, only, count == null ? Integer.MAX_VALUE : count);
        session.client().eventNotifications().subscribe(printer);
        Messages others = new Messages(printer);
        if (messages) {
            session.client().receivedMessages().subscribe(others);
        }
        context.note("listening for " + Durations.format(time)
                + (count == null ? "" : ", at most " + count + " notification" + (count == 1 ? "" : "s")));
        try {
            if (!printer.done.await(time.toMillis(), TimeUnit.MILLISECONDS)) {
                context.trace("the listening of " + time + " is over");
            }
        } finally {
            printer.cancel();
            others.cancel();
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
            count();
        }

        /** Shows a message, and counts it with the notifications. */
        synchronized void message(ReceivedMessage m) {
            if (printed.get() < max) {
                line(format, m);
                count();
            }
        }

        private void count() {
            if (printed.incrementAndGet() >= max) {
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

    /** Gives the other messages to the printer. */
    private static final class Messages implements Flow.Subscriber<ReceivedMessage> {
        private final Printer printer;
        private Flow.Subscription subscription;

        Messages(Printer printer) {
            this.printer = printer;
        }

        @Override
        public synchronized void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(ReceivedMessage m) {
            printer.message(m);
        }

        @Override
        public void onError(Throwable t) {
            printer.onError(t);
        }

        @Override
        public void onComplete() {
            printer.onComplete();
        }

        synchronized void cancel() {
            if (subscription != null) {
                subscription.cancel();
            }
        }
    }

    private void line(OutputFormat format, ReceivedMessage m) {
        Map<String, Object> f = new LinkedHashMap<>();
        String kind = fields(m.content(), f);
        String time = context.host().clock().instant().toString();
        if (format == OutputFormat.JSONL) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", MESSAGE_SCHEMA);
            doc.put("time", time);
            doc.put("kind", kind);
            doc.put("address", SiteCache.address(m.source()));
            doc.put("confirmed", m.confirmed());
            doc.put("content", f);
            context.println(Json.write(doc, false));
            return;
        }
        List<String> parts = new ArrayList<>();
        f.forEach((k, v) -> {
            if (v != null) {
                parts.add(k + " " + (v instanceof String s ? Text.escape(s) : Json.write(v, false)));
            }
        });
        context.println(Text.oneLine(time + "  " + SiteCache.address(m.source()) + "  " + kind + "  "
                + String.join(", ", parts)));
    }

    /** Puts the fields of a message in a map, and gives its kind. */
    private static String fields(Object content, Map<String, Object> f) {
        switch (content) {
            case TextMessage t -> {
                f.put("sourceDevice", t.textMessageSourceDevice().instance());
                f.put("class", t.messageClass().map(c -> switch (c) {
                    case TextMessageClass.OfNumeric n -> (Object) n.value();
                    case TextMessageClass.OfCharacter s -> s.value().text();
                    case TextMessageClass.Unknown u -> Values.plain(u.value());
                }).orElse(null));
                f.put("priority", t.messagePriority() == 0 ? "normal" : t.messagePriority() == 1 ? "urgent"
                        : String.valueOf(t.messagePriority()));
                f.put("message", t.message().text());
                return "text-message";
            }
            case PrivateTransfer p -> {
                f.put("vendor", p.vendorId());
                f.put("service", p.serviceNumber());
                f.put("parameters", p.parameters().map(Values::json).orElse(null));
                return "private-transfer";
            }
            case WriteGroupRequest g -> {
                f.put("group", g.groupNumber());
                f.put("priority", g.writePriority());
                f.put("inhibitDelay", g.inhibitDelay().orElse(null));
                f.put("channels", g.changeList().stream().map(c -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("channel", c.channel());
                    m.put("value", Values.json(ChannelValue.TYPE.encode(c.value())));
                    m.put("priority", c.overridingPriority().orElse(null));
                    return m;
                }).toList());
                return "write-group";
            }
            case WhoAmIRequest w -> {
                f.put("vendor", w.vendorId());
                f.put("model", w.modelName().text());
                f.put("serial", w.serialNumber().text());
                return "who-am-i";
            }
            case YouAreRequest y -> {
                f.put("vendor", y.vendorId());
                f.put("model", y.modelName().text());
                f.put("serial", y.serialNumber().text());
                f.put("instance", y.deviceIdentifier().map(ObjectIdentifier::instance).orElse(null));
                f.put("mac", y.deviceMacAddress().map(o -> HexFormat.of().formatHex(o.octets())).orElse(null));
                return "you-are";
            }
            case AuditNotificationRequest a -> {
                f.put("notifications", a.notifications().stream().map(n -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    AuditQueryCommand.notification(m, n);
                    return m;
                }).toList());
                return "audit-notification";
            }
            default -> {
                return "other";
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
