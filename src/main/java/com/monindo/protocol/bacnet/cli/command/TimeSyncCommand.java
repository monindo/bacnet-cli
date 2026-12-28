package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet time-sync}: the drift check of the time of devices, and its correction. */
@Command(name = "time-sync", description = "Check how far the time of devices is from the time of this computer "
        + "(--check: read only), or set it with TimeSynchronization or UTCTimeSynchronization. The service follows "
        + "what the device executes and whether it gives its UTC offset; a new check after the change is the proof. "
        + "Asks for confirmation; --dry-run shows the requests and sends nothing.")
public final class TimeSyncCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/time-sync/1";
    /** The shift of daylight saving time that the check assumes, because no property gives it. */
    static final Duration DST_SHIFT = Duration.ofMinutes(60);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE", arity = "0..*",
            description = "The devices: instances (1001), @Name, aliases of the site, or addresses.")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a discovery.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to wait for the answers of the discovery, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--check", description = "Only read the time of each device and report its drift: no change.")
    private boolean check;

    @Option(names = "--utc", description = "Send UTCTimeSynchronization to each device, whatever it gives.")
    private boolean utc;

    @Option(names = "--local", description = "Send TimeSynchronization, with the local time of the device, to each "
            + "device.")
    private boolean local;

    @Option(names = "--everyone", description = "Send one request to every device of the local network, with --utc "
            + "or --local, in place of one to each device. No device is read before or after it.")
    private boolean everyone;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public TimeSyncCommand(Context context) {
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
     * The result of a drift check.
     *
     * @param deviceTime the local date and time that the device gave, as text
     * @param utcOffset the UTC_Offset of the device, in minutes, if it gave one
     * @param dst the Daylight_Savings_Status of the device, if it gave one
     * @param drift the time of the device less the time of this computer
     * @param uncertainty the uncertainty of the drift
     * @param zoneAssumed whether the zone of this computer was used, because the device gives no UTC offset
     * @param services the Protocol_Services_Supported of the device, if it was read
     */
    record Drift(String deviceTime, Optional<Integer> utcOffset, Optional<Boolean> dst, Duration drift,
            Duration uncertainty, boolean zoneAssumed, Optional<BACnetValue> services) {
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "time-sync");
        if (!check) {
            gate.checkAllowed();
        }
        OutputFormat format = context.format("time-sync", OUTPUTS);
        if (utc && local) {
            throw new CliException(ExitCode.USAGE, "give --utc or --local, not both");
        }
        if (check && (utc || local)) {
            throw new CliException(ExitCode.USAGE, "--check sends nothing: --utc and --local do not go with it");
        }
        if (everyone) {
            return broadcast(gate, format);
        }
        List<DeviceIdentifier> targets = Targets.of(context, devices, all, wait, "time-sync");
        Map<DeviceIdentifier, Map<String, Object>> rows = new LinkedHashMap<>();
        Map<DeviceIdentifier, Drift> before = new LinkedHashMap<>();
        ExitCode first = null;
        int succeeded = 0;
        int step = 0;
        for (DeviceIdentifier dev : targets) {
            context.host().progress().step("device", step++, targets.size());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("device", dev.instance());
            rows.put(dev, m);
            try {
                Drift d = drift(context, dev, !check);
                before.put(dev, d);
                put(m, d);
                succeeded++;
            } catch (BACnetException e) {
                first = first == null ? ExitCode.of(e) : first;
                m.put("error", Failure.json(e));
                context.note("warning: device " + dev.instance() + ": " + Failure.text(e));
            } catch (CliException e) {
                if (e.exitCode() != ExitCode.DEVICE_ERROR) {
                    throw e;
                }
                m.put("error", Map.of("kind", "time", "message", e.getMessage()));
                context.note("warning: " + e.getMessage());
                first = first == null ? ExitCode.DEVICE_ERROR : first;
            }
        }
        if (!check) {
            List<Action> plan = new ArrayList<>();
            for (Map.Entry<DeviceIdentifier, Drift> e : before.entrySet()) {
                Optional<String> service = service(e.getValue());
                Map<String, Object> m = rows.get(e.getKey());
                m.put("service", service.orElse(null));
                if (service.isEmpty()) {
                    context.note("note: device " + e.getKey().instance() + " executes neither TimeSynchronization nor "
                            + "UTCTimeSynchronization: no correction");
                    continue;
                }
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("driftMs", e.getValue().drift().toMillis());
                plan.add(new Action(e.getKey(), Changes.address(context, e.getKey()), service.get(), Optional.empty(),
                        fields, (service.get().startsWith("utc") ? "UTC time synchronization"
                                : "time synchronization") + " (drift " + millis(e.getValue().drift()) + ")"));
            }
            Session session = context.session();
            SafetyGate.Result result = plan.isEmpty() ? SafetyGate.Result.DRY_RUN : gate.apply(plan, a -> {
                Instant now = context.host().clock().instant();
                Drift d = before.get(a.device());
                context.trace(a.service() + " to device " + a.device().instance());
                if (a.service().equals("utc-time-synchronization")) {
                    session.await(session.client().utcTimeSynchronization(a.device(), now));
                } else {
                    session.await(session.client().timeSynchronization(a.device(), deviceLocal(d, now)));
                }
            });
            boolean sent = result == SafetyGate.Result.SENT && !plan.isEmpty();
            for (Action a : plan) {
                Map<String, Object> m = rows.get(a.device());
                m.put("sent", sent);
                if (sent) {
                    try {
                        Drift after = drift(context, a.device(), false);
                        m.put("driftAfterMs", after.drift().toMillis());
                    } catch (BACnetException | CliException e) {
                        m.put("driftAfterMs", null);
                        context.note("warning: device " + a.device().instance() + ": the check after the change "
                                + "failed");
                    }
                }
            }
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("check", check);
            doc.put("dryRun", !check && context.options().dryRun());
            doc.put("devices", new ArrayList<>(rows.values()));
            context.println(Json.write(doc, true));
        } else {
            Table t = check ? new Table("DEVICE", "DEVICE TIME", "DRIFT", "UNCERTAINTY", "NOTE")
                    : new Table("DEVICE", "DEVICE TIME", "DRIFT", "SERVICE", "DRIFT AFTER");
            for (Map<String, Object> m : rows.values()) {
                Object drift = m.get("driftMs");
                String d = drift == null ? "" : drift + " ms";
                if (check) {
                    t.row(m.get("device"), m.getOrDefault("deviceTime", ""), d,
                            m.containsKey("uncertaintyMs") ? "±" + m.get("uncertaintyMs") + " ms" : "",
                            m.containsKey("error") ? "failed" : Boolean.TRUE.equals(m.get("zoneAssumed"))
                                    ? "zone of this computer assumed" : "");
                } else {
                    Object after = m.get("driftAfterMs");
                    t.row(m.get("device"), m.getOrDefault("deviceTime", ""), d,
                            m.get("service") == null ? "" : m.get("service"), after == null ? "" : after + " ms");
                }
            }
            context.print(t.render());
        }
        return Failure.exit(succeeded, first);
    }

    private int broadcast(SafetyGate gate, OutputFormat format) throws BACnetException, InterruptedException {
        if (!devices.isEmpty() || all || check || utc == local) {
            throw new CliException(ExitCode.USAGE, "--everyone goes with --utc or --local, and with no DEVICE, no "
                    + "--all and no --check");
        }
        String service = utc ? "utc-time-synchronization" : "time-synchronization";
        Announcement a = new Announcement(Announcement.EVERY_DEVICE, Optional.empty(), service, Map.of(),
                (utc ? "UTC time synchronization" : "time synchronization, with the local time of this computer,")
                        + " to every device of the local network");
        Session session = context.session();
        SafetyGate.Result result = gate.apply(List.of(a), x -> {
            Instant now = context.host().clock().instant();
            session.await(utc ? session.client().broadcastUtcTimeSynchronization(now) : session.client()
                    .broadcastTimeSynchronization(LocalDateTime.ofInstant(now, ZoneId.systemDefault())));
        });
        boolean sent = result == SafetyGate.Result.SENT;
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("check", false);
            doc.put("dryRun", !sent);
            doc.put("broadcast", service);
            doc.put("devices", List.of());
            context.println(Json.write(doc, true));
        } else {
            context.println((sent ? "sent: " : "dry run, not sent: ") + SafetyGate.describe(a));
        }
        if (sent) {
            context.note("note: no device answers this service; 'bacnet time-sync --all --check' shows the result");
        }
        return ExitCode.SUCCESS.code();
    }

    private static void put(Map<String, Object> m, Drift d) {
        m.put("deviceTime", d.deviceTime());
        m.put("utcOffset", d.utcOffset().orElse(null));
        m.put("daylightSavings", d.dst().orElse(null));
        m.put("driftMs", d.drift().toMillis());
        m.put("uncertaintyMs", d.uncertainty().toMillis());
        m.put("zoneAssumed", d.zoneAssumed());
    }

    private static String millis(Duration d) {
        return d.toMillis() + " ms";
    }

    /** The service of a correction: UTC when the device gives its offset and executes it, else the local one. */
    private Optional<String> service(Drift d) {
        if (utc) {
            return Optional.of("utc-time-synchronization");
        }
        if (local) {
            return Optional.of("time-synchronization");
        }
        boolean utcService = Capabilities.executes(d.services(), "utc-time-synchronization").orElse(false);
        boolean localService = Capabilities.executes(d.services(), "time-synchronization").orElse(false);
        if (d.utcOffset().isPresent() && utcService) {
            return Optional.of("utc-time-synchronization");
        }
        if (localService) {
            return Optional.of("time-synchronization");
        }
        return utcService ? Optional.of("utc-time-synchronization") : Optional.empty();
    }

    /** The local time of a device at an instant: from its UTC offset and daylight saving, else this computer's zone. */
    static LocalDateTime deviceLocal(Drift d, Instant now) {
        if (d.utcOffset().isEmpty()) {
            return LocalDateTime.ofInstant(now, ZoneId.systemDefault());
        }
        LocalDateTime standard = LocalDateTime.ofInstant(now, ZoneOffset.UTC).minusMinutes(d.utcOffset().get());
        return d.dst().orElse(false) ? standard.plus(DST_SHIFT) : standard;
    }

    /**
     * The drift check of one device: one read of its local date and time, UTC offset and daylight saving status.
     *
     * @param context the run
     * @param dev the device
     * @param services whether to read Protocol_Services_Supported too
     * @return the drift
     * @throws CliException with {@link ExitCode#DEVICE_ERROR} when the device gives no complete date and time
     */
    static Drift drift(Context context, DeviceIdentifier dev, boolean services) throws BACnetException,
            InterruptedException {
        ObjectIdentifier device = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>(List.of(
                Reads.ref(device, PropertyIdentifier.LOCAL_DATE),
                        Reads.ref(device, PropertyIdentifier.LOCAL_TIME),
                        Reads.ref(device, PropertyIdentifier.UTC_OFFSET),
                        Reads.ref(device, PropertyIdentifier.DAYLIGHT_SAVINGS_STATUS)));
        if (services) {
            refs.add(Reads.ref(device, PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED));
        }
        Instant t0 = context.host().clock().instant();
        List<PropertyResult> r = Reads.batch(context, dev, refs);
        Instant t1 = context.host().clock().instant();
        if (r.get(0).value().isEmpty() || !(r.get(0).value().get() instanceof BACnetValue.Date date)
                || r.get(1).value().isEmpty() || !(r.get(1).value().get() instanceof BACnetValue.Time time)) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " gives no Local_Date and "
                    + "Local_Time");
        }
        Optional<LocalDateTime> ldt = Times.local(date, time);
        if (ldt.isEmpty()) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " gives a date or a time with "
                    + "an open field: " + Times.dateTime(date, time));
        }
        Optional<Integer> offset = r.get(2).value().filter(v -> v instanceof BACnetValue.Signed)
                .map(v -> (int) ((BACnetValue.Signed) v).value());
        Optional<Boolean> dst = r.get(3).value().filter(v -> v instanceof BACnetValue.Bool)
                .map(v -> ((BACnetValue.Bool) v).value());
        Instant deviceInstant;
        if (offset.isPresent()) {
            LocalDateTime standard = dst.orElse(false) ? ldt.get().minus(DST_SHIFT) : ldt.get();
            deviceInstant = standard.plusMinutes(offset.get()).toInstant(ZoneOffset.UTC);
        } else {
            deviceInstant = ldt.get().atZone(ZoneId.systemDefault()).toInstant();
        }
        Duration half = Duration.between(t0, t1).dividedBy(2);
        Instant middle = t0.plus(half);
        Duration uncertainty = time.hundredths() < 0 ? half.plusMillis(10) : half;
        return new Drift(Times.dateTime(date, time), offset, dst, Duration.between(middle, deviceInstant),
                uncertainty, offset.isEmpty(), services ? r.get(4).value() : Optional.empty());
    }
}
