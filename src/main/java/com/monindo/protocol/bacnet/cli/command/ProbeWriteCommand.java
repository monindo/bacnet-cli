package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.command.ProbeActionChecks.Alarm;
import com.monindo.protocol.bacnet.cli.command.ProbeActionChecks.Copy;
import com.monindo.protocol.bacnet.cli.command.ProbeActionChecks.Options;
import com.monindo.protocol.bacnet.cli.command.ProbeObjectChecks.Notifier;
import com.monindo.protocol.bacnet.cli.command.ProbeObjectChecks.Weekly;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.command.ProbeWriteChecks.Channel;
import com.monindo.protocol.bacnet.cli.command.ProbeWriter.NotRestored;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code bacnet probe-write}: writes to the objects that the user names, checks what each write did, and takes it back.
 * Without {@code --object}, it lists the objects that can be checked and writes nothing.
 */
@Command(name = "probe-write", description = "Check the writes to one device, on a test bench only, and write a report "
        + "to a file. THE OUTPUTS MOVE: the command writes a value that differs from the present one to each object of "
        + "--object, several times, checks the effect, then puts back the state from before, also on a failure and on Ctrl+C. Without "
        + "--object, it lists the objects and writes nothing. More options permit more checks: new objects, a file, an alarm, the "
        + "clock, communication control, a backup, a restore, a restart. The confirmation and --dry-run show each request. The report "
        + "holds the address, the object names and the values. The command sends it to nobody.")
public final class ProbeWriteCommand extends BaseCommand {

    /** The schema of the report. */
    public static final String SCHEMA = "bacnet-probe-write/1";
    /** The schema of the list of objects and of the dry run. */
    static final String PLAN_SCHEMA = "bacnet-cli/probe-write-plan/1";
    /** The most objects of one run. */
    static final int MAX_OBJECTS = 16;
    /** The most objects in the list. */
    static final int MAX_LISTED = 200;
    /** How long Ctrl+C waits for the report, after the state is back. */
    private static final Duration REPORT_WAIT = Duration.ofSeconds(5);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final Set<ObjectType> INPUTS = Set.of(ObjectType.ANALOG_INPUT, ObjectType.BINARY_INPUT,
            ObjectType.MULTI_STATE_INPUT);
    private static final Set<ObjectType> POINTS = Set.of(ObjectType.ANALOG_OUTPUT, ObjectType.BINARY_OUTPUT,
            ObjectType.MULTI_STATE_OUTPUT, ObjectType.ANALOG_VALUE, ObjectType.BINARY_VALUE,
            ObjectType.MULTI_STATE_VALUE, ObjectType.INTEGER_VALUE, ObjectType.POSITIVE_INTEGER_VALUE,
            ObjectType.LARGE_ANALOG_VALUE, ObjectType.CHARACTERSTRING_VALUE);
    private static final List<PropertyIdentifier> STATE = List.of(PropertyIdentifier.OBJECT_NAME,
            PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.PRIORITY_ARRAY, PropertyIdentifier.RELINQUISH_DEFAULT,
            PropertyIdentifier.MIN_PRES_VALUE, PropertyIdentifier.MAX_PRES_VALUE, PropertyIdentifier.NUMBER_OF_STATES,
            PropertyIdentifier.OUT_OF_SERVICE);
    private static final Map<PropertyIdentifier, String> IDENTITY = Map.of(PropertyIdentifier.VENDOR_NAME, "vendorName",
            PropertyIdentifier.MODEL_NAME, "modelName", PropertyIdentifier.FIRMWARE_REVISION, "firmwareRevision",
            PropertyIdentifier.APPLICATION_SOFTWARE_VERSION, "applicationSoftwareVersion",
            PropertyIdentifier.VENDOR_IDENTIFIER, "vendorId", PropertyIdentifier.PROTOCOL_REVISION, "protocolRevision",
            PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED, "");

    @Parameters(index = "0", paramLabel = "DEVICE", description = "The device: its instance, or its name in the "
            + "site profile.")
    private String device;

    @Option(names = "--object", paramLabel = "OBJECT", description = "An object to write, such as ao:1, at most 16. "
            + "Repeat the option for more. An input gets a write of its present value only. A Notification Class and a "
            + "Schedule need --allow-objects, a File needs --allow-file.")
    private List<String> names = List.of();

    @Option(names = "--priority", paramLabel = "N", description = "The write priority, 1 to 16 but not 6, for the "
            + "commandable objects. The slot must be empty. The default priority of the site does not count here.")
    private Integer priority;

    @Option(names = "--allow-objects", description = "Create objects and delete them again. Also add a destination to "
            + "each Notification Class of --object and remove it, and write the week of each Schedule of --object back.")
    private boolean allowObjects;

    @Option(names = "--allow-file", description = "Write the present content of each File of --object back, at most "
            + "64 KiB each.")
    private boolean allowFile;

    @Option(names = "--acknowledge", paramLabel = "OBJECT", description = "Acknowledge one transition of the event of "
            + "this object. Nothing can take this back.")
    private String acknowledge;

    @Option(names = "--time-sync", description = "Set the clock of the device to the time of this computer. Nothing can "
            + "take this back.")
    private boolean timeSync;

    @Option(names = "--communication-control", description = "Disable the initiation of the device for a moment, at most "
            + "one minute, then enable it. The password comes from the site profile, the environment variable "
            + "BACNET_DEVICE_PASSWORD or a prompt, also for a backup, a restore and a restart.")
    private boolean communicationControl;

    @Option(names = "--backup", description = "Run the backup procedure of the device, and read its configuration files.")
    private boolean backup;

    @Option(names = "--restore", description = "With --backup: restore the device from this backup. A FAILURE CAN LEAVE THE "
            + "DEVICE WITHOUT A CONFIGURATION. The backup stays in the directory probe-write-backup-DEVICE-DATE.")
    private boolean restore;

    @Option(names = "--restart", description = "Restart the device (warm start), and wait until it answers. The outputs can "
            + "move.")
    private boolean restart;

    @Option(names = "--file", paramLabel = "FILE", description = "Write the report to this file. Default: "
            + "probe-write-DATE-ID.json in the working directory.")
    private Path file;

    @Option(names = "--force", description = "Replace the file if it exists.")
    private boolean force;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ProbeWriteCommand(Context context) {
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

    /** What the run writes to. */
    private record Named(List<WriteTarget> targets, List<WriteTarget> inputs, List<Channel> channels,
            List<Notifier> notifiers, List<Weekly> schedules, List<Copy> files) {

        /** Whether an object gets a write of its present value. */
        boolean values() {
            return !targets.isEmpty() || !inputs.isEmpty() || !channels.isEmpty();
        }
    }

    /** Whether an option asks for a check that needs no object of {@code --object}. */
    private boolean actions() {
        return allowObjects || acknowledge != null || timeSync || communicationControl || backup || restart;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "probe-write");
        gate.checkAllowed();
        OutputFormat format = context.format("probe-write", OUTPUTS);
        Optional<Priority> level = level();
        if (force && file == null) {
            throw new CliException(ExitCode.USAGE, "--force goes with --file");
        }
        Path out = file == null ? null : context.host().directory().resolve(file);
        if (out != null && !force && Files.exists(out, LinkOption.NOFOLLOW_LINKS)) {
            throw new CliException(ExitCode.USAGE, out + " exists: give --force to replace it");
        }
        if (names.size() > MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "at most " + MAX_OBJECTS + " objects");
        }
        if (restore && !backup) {
            throw new CliException(ExitCode.USAGE, "--restore goes with --backup");
        }
        if (restore && !Files.isWritable(context.host().directory())) {
            throw new CliException(ExitCode.USAGE, "--restore keeps the backup in the working directory, and "
                    + context.host().directory() + " cannot be written");
        }
        Session session = context.session();
        session.reportAnomalies();
        List<Check> checks = new ArrayList<>();
        List<NotRestored> left;
        boolean unrecorded;
        List<Json.Raw> anomalies;
        DeviceProbe p;
        CountDownLatch finished = new CountDownLatch(1);
        try (AnomalyCapture capture = new AnomalyCapture(context.options().anomalyReports())) {
            p = new DeviceProbe(context, new Devices(context).resolve(device, true, Optional.empty()).device());
            if (names.isEmpty() && !actions()) {
                if (allowFile) {
                    throw new CliException(ExitCode.USAGE, "--allow-file goes with --object, such as --object file:1");
                }
                list(p, format);
                return ExitCode.SUCCESS.code();
            }
            Named named = named(p, level);
            identity(p);
            ProbeWriter writer = new ProbeWriter(context, p, gate);
            ProbeWriteChecks run = new ProbeWriteChecks(p, writer, named.targets(), named.inputs(), named.channels(),
                    level);
            Optional<SecretReference> reference = Passwords.reference(context, device, p.dev);
            Options options = new Options(timeSync, communicationControl, restart, backup, restore);
            char[][] secret = new char[1][];
            ProbeActionChecks actions = new ProbeActionChecks(context, p, writer, gate, options, alarm(p), named.files(),
                    reference, () -> secret[0] == null ? null : secret[0].clone(), backupDirectory(p));
            Optional<ProbeObjectChecks> objects = allowObjects ? Optional.of(new ProbeObjectChecks(p, writer,
                    session.await(session.client().readObjectList(p.dev)), named.notifiers(), named.schedules()))
                    : Optional.empty();
            List<Request> plan = new ArrayList<>(named.values() ? run.plan() : List.of());
            objects.ifPresent(o -> plan.addAll(o.plan()));
            plan.addAll(actions.plan());
            if (plan.isEmpty()) {
                throw new CliException(ExitCode.REFUSED, "refused: device " + p.dev.instance() + " announces no service "
                        + "of the checks that you chose. Nothing was sent.");
            }
            actions.warnings().forEach(w -> context.note("warning: " + w));
            named.targets().forEach(t -> context.note(says(t, level)));
            if (!context.options().dryRun() && !context.options().yes()) {
                context.note("the requests that the run can send:");
                plan.forEach(r -> context.note("  " + SafetyGate.describe(r)));
            }
            if (gate.confirmPlan(plan) == SafetyGate.Result.DRY_RUN) {
                dryRun(p, format, plan);
                return ExitCode.SUCCESS.code();
            }
            if (options.password()) {
                // Once and before the first request: the clean-up after Ctrl+C cannot ask for it.
                secret[0] = Passwords.read(context, reference, p.dev);
            }
            Runnable unhook = session.beforeStop(() -> {
                context.note("stopped: putting back the state from before");
                warn(writer.finish());
                try {
                    // Give the command the time to write its report before the process stops.
                    if (!finished.await(REPORT_WAIT.toNanos(), TimeUnit.NANOSECONDS)) {
                        context.note("warning: the report is not written");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            boolean ended = false;
            try {
                try {
                    if (named.values()) {
                        run.run(checks);
                    }
                    if (objects.isPresent()) {
                        objects.get().run(checks);
                    }
                    actions.run(checks);
                } catch (InterruptedException e) {
                    if (!p.isStopped()) {
                        throw e;
                    }
                } finally {
                    ended = p.isStopped();
                    left = writer.finish();
                    unrecorded = writer.isUnrecorded();
                    if (secret[0] != null) {
                        Arrays.fill(secret[0], '\0');
                    }
                    if (!ended) {
                        warn(left);
                    }
                }
                anomalies = capture.await(session.reportIds(), session.reportIds().isEmpty() ? Duration.ZERO
                        : ProbeCommand.REPORT_WAIT);
                report(p, format, checks, left, anomalies, level, ended, out);
            } finally {
                finished.countDown();
                unhook.run();
            }
        }
        return (!left.isEmpty() ? ExitCode.PARTIAL : unrecorded ? ExitCode.INTERNAL : ExitCode.SUCCESS).code();
    }

    private Path backupDirectory(DeviceProbe p) {
        String time = Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString()
                .replaceAll("[-:]", "");
        return context.host().directory().resolve("probe-write-backup-" + p.dev.instance() + "-" + time);
    }

    /** The alarm of {@code --acknowledge}: the transition into the present state, else the first open one. */
    private Optional<Alarm> alarm(DeviceProbe p) throws BACnetException, InterruptedException {
        if (acknowledge == null) {
            return Optional.empty();
        }
        ObjectIdentifier o = new ObjectResolver(context).resolve(p.dev, acknowledge, true);
        Optional<EventSummary> found = Events.read(context, p.dev, new boolean[1]).stream()
                .filter(s -> s.object().equals(o)).findFirst();
        if (found.isEmpty()) {
            throw refused(o, "has no event to acknowledge");
        }
        EventTransitions done = found.get().acknowledgedTransitions();
        int into = Events.transitionInto(found.get().eventState().name());
        for (int i : new int[] {into, 0, 1, 2}) {
            if (!Events.acknowledged(done, i)) {
                return Optional.of(new Alarm(o, i, found.get()));
            }
        }
        throw refused(o, "has no transition to acknowledge: each one is acknowledged");
    }

    private Optional<Priority> level() {
        if (priority == null) {
            return Optional.empty();
        }
        if (priority < 1 || priority > 16) {
            throw new CliException(ExitCode.USAGE, "--priority: must be 1 to 16");
        }
        if (priority == 6) {
            throw new CliException(ExitCode.USAGE, "--priority: 6 is for the minimum on and off times of the device");
        }
        if (priority <= 2) {
            context.note("warning: priority " + priority + " is for life safety");
        }
        return Optional.of(Priority.of(priority));
    }

    // ---- without --object ----------------------------------------------------------------------------------------

    private void list(DeviceProbe p, OutputFormat format) throws BACnetException, InterruptedException {
        List<ObjectIdentifier> all = p.session.await(p.session.client().readObjectList(p.dev)).stream()
                .filter(o -> POINTS.contains(o.type()) || o.type().equals(ObjectType.CHANNEL)).toList();
        List<ObjectIdentifier> some = all.subList(0, Math.min(all.size(), MAX_LISTED));
        List<PropertyResult> r = Reads.batch(context, p.dev, some.stream().flatMap(o -> List.of(
                Reads.ref(o, PropertyIdentifier.OBJECT_NAME), Reads.ref(o, PropertyIdentifier.PRIORITY_ARRAY))
                .stream()).toList());
        int level = priority == null ? 8 : priority;
        List<Object> json = new ArrayList<>();
        Table table = new Table("OBJECT", "NAME", "WRITE", "IN CONTROL");
        Optional<String> example = Optional.empty();
        for (int i = 0; i < some.size(); i++) {
            ObjectIdentifier o = some.get(i);
            String name = r.get(2 * i).value().map(v -> ProbeReport.text(Values.plain(v), 60)).orElse("");
            List<BACnetValue> slots = slots(r.get(2 * i + 1).value());
            boolean free = !slots.isEmpty() && slots.get(level - 1) instanceof BACnetValue.Null;
            String write;
            String control = "-";
            if (o.type().equals(ObjectType.CHANNEL)) {
                write = "writes to its members: name them too";
            } else if (slots.isEmpty()) {
                write = "not commandable, not sure";
            } else {
                write = "commandable, slot " + level + (free ? " empty" : " in use");
                control = "relinquish-default";
                for (int s = 15; s >= 0; s--) {
                    control = slots.get(s) instanceof BACnetValue.Null ? control : "slot " + (s + 1);
                }
            }
            if (free && example.isEmpty()) {
                example = Optional.of(Values.object(o) + " --priority " + level);
            }
            table.row(Values.object(o), name, write, control);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", Values.object(o));
            m.put("name", name);
            m.put("write", write);
            m.put("inControl", control);
            json.add(m);
        }
        if (format == OutputFormat.JSON) {
            context.println(Json.write(plan(p, "objects", json), true));
        } else if (!some.isEmpty()) {
            context.println("objects of device " + p.dev.instance() + " that can be checked:");
            context.print(table.render());
        }
        if (all.size() > some.size()) {
            context.note("and " + (all.size() - some.size()) + " more");
        }
        if (all.isEmpty()) {
            context.note("device " + p.dev.instance() + " has no object that this command can write. Nothing was sent.");
            return;
        }
        context.note("Nothing was sent. Choose objects that move no equipment, then run:");
        context.note("  bacnet probe-write " + p.dev.instance() + " --object " + example.orElse("OBJECT")
                + " --dry-run");
    }

    private static Map<String, Object> plan(DeviceProbe p, String key, List<Object> items) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", PLAN_SCHEMA);
        doc.put("device", p.dev.instance());
        doc.put("sent", false);
        doc.put(key, items);
        return doc;
    }

    private void dryRun(DeviceProbe p, OutputFormat format, List<Request> plan) {
        if (format == OutputFormat.JSON) {
            context.println(Json.write(plan(p, "requests", plan.stream().map(r -> (Object) SafetyGate.describe(r))
                    .toList()), true));
        } else {
            plan.forEach(r -> context.println("dry run, not sent: " + SafetyGate.describe(r)));
        }
    }

    // ---- the objects of the run ----------------------------------------------------------------------------------

    private static CliException refused(ObjectIdentifier o, String why) {
        return new CliException(ExitCode.REFUSED, "refused: " + Values.object(o) + " " + why + ". Nothing was sent.");
    }

    private Named named(DeviceProbe p, Optional<Priority> level) throws BACnetException, InterruptedException {
        ObjectResolver resolver = new ObjectResolver(context);
        List<ObjectIdentifier> objects = new ArrayList<>();
        for (String n : names) {
            ObjectIdentifier o = resolver.resolve(p.dev, n, true);
            if (objects.contains(o)) {
                throw new CliException(ExitCode.USAGE, Values.object(o) + " is given twice");
            }
            boolean config = o.type().equals(ObjectType.NOTIFICATION_CLASS) || o.type().equals(ObjectType.SCHEDULE);
            if (config && !allowObjects || o.type().equals(ObjectType.FILE) && !allowFile) {
                throw new CliException(ExitCode.USAGE, Values.object(o) + ": give " + (config ? "--allow-objects"
                        : "--allow-file") + " to check an object of this type");
            }
            if (!config && !o.type().equals(ObjectType.FILE) && !POINTS.contains(o.type()) && !INPUTS.contains(o.type()) && !o.type().equals(ObjectType.CHANNEL)) {
                throw new CliException(ExitCode.USAGE, Values.object(o) + ": this command writes no object of this "
                        + "type");
            }
            objects.add(o);
        }
        List<WriteTarget> targets = new ArrayList<>();
        List<WriteTarget> inputs = new ArrayList<>();
        List<Notifier> notifiers = new ArrayList<>();
        List<Weekly> schedules = new ArrayList<>();
        List<Copy> files = new ArrayList<>();
        for (ObjectIdentifier o : objects) {
            if (o.type().equals(ObjectType.NOTIFICATION_CLASS)) {
                notifiers.add(Notifier.of(o, value(p, o, PropertyIdentifier.RECIPIENT_LIST)));
            } else if (o.type().equals(ObjectType.SCHEDULE)) {
                BACnetValue week = value(p, o, PropertyIdentifier.WEEKLY_SCHEDULE);
                schedules.add(new Weekly(o, week, p.session.await(p.session.client().readProperty(p.dev, o,
                        PropertyReference.of(PropertyIdentifier.WEEKLY_SCHEDULE, 1)))));
            } else if (o.type().equals(ObjectType.FILE)) {
                files.add(copy(p, o));
            }
            if (!POINTS.contains(o.type()) && !INPUTS.contains(o.type())) {
                continue;
            }
            WriteTarget t = target(p, o, level);
            (INPUTS.contains(o.type()) ? inputs : targets).add(t);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("object", Values.object(o));
            point.put("object-name", t.name());
            point.put("present-value", ProbeReport.text(Values.plain(t.present()), ProbeReport.MAX_VALUE));
            p.points.add(point);
        }
        List<Channel> channels = new ArrayList<>();
        for (ObjectIdentifier o : objects) {
            if (o.type().equals(ObjectType.CHANNEL)) {
                channels.add(channel(p, o, targets));
            }
        }
        if (!channels.isEmpty()) {
            alone(p, channels);
        }
        return new Named(targets, inputs, channels, notifiers, schedules, files);
    }

    private BACnetValue value(DeviceProbe p, ObjectIdentifier o, PropertyIdentifier prop) throws BACnetException,
            InterruptedException {
        PropertyResult r = Reads.batch(context, p.dev, List.of(Reads.ref(o, prop))).get(0);
        return r.value().orElseThrow(() -> refused(o, "has no " + prop.name() + " that can be read ("
                + Reads.errorText(r.error().orElseThrow()) + ")"));
    }

    private Copy copy(DeviceProbe p, ObjectIdentifier o) throws BACnetException, InterruptedException {
        PropertyResult r = Reads.batch(context, p.dev, List.of(Reads.ref(o, PropertyIdentifier.READ_ONLY))).get(0);
        if (r.value().orElse(null) instanceof BACnetValue.Bool b && b.value()) {
            throw refused(o, "is read-only");
        }
        FileTransfer.Content c;
        try {
            c = FileTransfer.read(context, p.dev, o, FileTransfer.recordAccess(context, p.dev, o),
                    ProbeActionChecks.MAX_FILE);
        } catch (CliException e) {
            if (e.exitCode() != ExitCode.PARTIAL) {
                throw e;
            }
            throw refused(o, "is larger than " + ProbeActionChecks.MAX_FILE + " octets");
        }
        if (c.size() == 0) {
            throw refused(o, "is empty");
        }
        return new Copy(o, c);
    }

    private WriteTarget target(DeviceProbe p, ObjectIdentifier o, Optional<Priority> level) throws BACnetException,
            InterruptedException {
        List<PropertyResult> r = Reads.batch(context, p.dev, STATE.stream().map(x -> Reads.ref(o, x)).toList());
        if (r.get(1).value().isEmpty()) {
            throw refused(o, "has no present-value that can be read (" + Reads.errorText(r.get(1).error().orElseThrow())
                    + ")");
        }
        BACnetValue present = r.get(1).value().get();
        String name = r.get(0).value().map(v -> ProbeReport.text(Values.plain(v), ProbeReport.MAX_VALUE)).orElse("");
        if (INPUTS.contains(o.type())) {
            if (!(r.get(7).value().orElse(null) instanceof BACnetValue.Bool b) || b.value()) {
                throw refused(o, "is out of service, or does not say that it is in service: a write would change it");
            }
            return new WriteTarget(o, name, present, List.of(), Optional.empty(), Optional.empty(), "it is an input");
        }
        List<BACnetValue> slots = slots(r.get(2).value());
        if (slots.isEmpty() && (r.get(2).value().isPresent() || !r.get(2).error().orElseThrow().errorCode()
                .equals(ErrorCode.UNKNOWN_PROPERTY))) {
            throw refused(o, "does not say if it is commandable: its priority-array cannot be read");
        }
        if (!slots.isEmpty()) {
            if (level.isEmpty()) {
                throw new CliException(ExitCode.USAGE, Values.object(o) + " is commandable: give --priority. The default "
                        + "priority of the site does not count here. Nothing was sent.");
            }
            int n = level.get().level();
            if (!(slots.get(n - 1) instanceof BACnetValue.Null)) {
                throw refused(o, "has slot " + n + " in use, with the value " + ProbeReport.text(Values.plain(
                        slots.get(n - 1)), 40) + ": give another --priority, or another object");
            }
        }
        Optional<BACnetValue> test = WriteTarget.choose(o.type(), present, r.get(4).value(), r.get(5).value(),
                r.get(6).value());
        return new WriteTarget(o, name, present, slots, r.get(3).value(), test, test.isPresent() ? ""
                : "there is no other value to write for the present value " + ProbeReport.text(Values.plain(present),
                        40));
    }

    /** The 16 slots, or an empty list when the value is not a Priority_Array. */
    private static List<BACnetValue> slots(Optional<BACnetValue> v) {
        return v.map(Values::elements).filter(l -> l.size() == 16).orElse(List.of());
    }

    private Channel channel(DeviceProbe p, ObjectIdentifier o, List<WriteTarget> targets) throws BACnetException,
            InterruptedException {
        List<PropertyResult> r = Reads.batch(context, p.dev, List.of(
                Reads.ref(o, PropertyIdentifier.LIST_OF_OBJECT_PROPERTY_REFERENCES),
                Reads.ref(o, PropertyIdentifier.CHANNEL_NUMBER), Reads.ref(o, PropertyIdentifier.CONTROL_GROUPS),
                Reads.ref(o, PropertyIdentifier.EXECUTION_DELAY)));
        if (r.get(3).value().map(Values::elements).orElse(List.of()).stream().anyMatch(
                v -> v instanceof BACnetValue.Unsigned u && u.value() != 0)) {
            throw refused(o, "has an execution-delay: a member can change after the end of the check");
        }
        if (r.get(0).value().isEmpty() || !(r.get(1).value().orElse(null) instanceof BACnetValue.Unsigned number)) {
            throw refused(o, "does not give its members and its channel number");
        }
        List<WriteTarget> members = new ArrayList<>();
        for (DeviceObjectPropertyReference m : Datatypes.listOf(DeviceObjectPropertyReference.TYPE)
                .decode(r.get(0).value().get())) {
            if (m.objectIdentifier().instance() == ObjectIdentifier.MAX_INSTANCE) {
                continue; // an element that is not used
            }
            String member = Values.object(m.objectIdentifier()) + " " + m.propertyIdentifier().name();
            if (m.deviceIdentifier().isPresent() && !m.deviceIdentifier().get().equals(p.deviceObject)) {
                throw refused(o, "has a member in another device: " + member + " of "
                        + Values.object(m.deviceIdentifier().get()));
            }
            Optional<WriteTarget> t = targets.stream().filter(x -> x.object().equals(m.objectIdentifier())).findFirst();
            if (t.isEmpty() || !m.propertyIdentifier().equals(PropertyIdentifier.PRESENT_VALUE)
                    || m.propertyArrayIndex().isPresent()) {
                throw refused(o, "writes to " + member + ": name each member with --object; only a present-value can be "
                        + "a member");
            }
            members.add(t.get());
        }
        return new Channel(o, number.value(), groups(r.get(2)).stream().findFirst().orElse(0L), members);
    }

    private static List<Long> groups(PropertyResult r) {
        return r.value().map(Values::elements).orElse(List.of()).stream()
                .filter(v -> v instanceof BACnetValue.Unsigned u && u.value() != 0)
                .map(v -> ((BACnetValue.Unsigned) v).value()).toList();
    }

    /** Refuses a channel when another channel of the device takes the same request. */
    private void alone(DeviceProbe p, List<Channel> channels) throws BACnetException, InterruptedException {
        List<ObjectIdentifier> all = p.session.await(p.session.client().readObjectList(p.dev)).stream()
                .filter(o -> o.type().equals(ObjectType.CHANNEL)).toList();
        List<PropertyResult> r = Reads.batch(context, p.dev, all.stream().flatMap(o -> List.of(
                Reads.ref(o, PropertyIdentifier.CHANNEL_NUMBER), Reads.ref(o, PropertyIdentifier.CONTROL_GROUPS))
                .stream()).toList());
        for (Channel c : channels) {
            for (int i = 0; i < all.size(); i++) {
                boolean number = !(r.get(2 * i).value().orElse(null) instanceof BACnetValue.Unsigned u)
                        || u.value() == c.number();
                boolean group = r.get(2 * i + 1).value().isEmpty() || groups(r.get(2 * i + 1)).contains(c.group());
                if (!all.get(i).equals(c.object()) && number && group) {
                    throw refused(c.object(), "shares its channel number and its control group with "
                            + Values.object(all.get(i)) + ", or that channel does not tell them");
                }
            }
        }
    }

    private void identity(DeviceProbe p) throws BACnetException, InterruptedException {
        DeviceIdentifier dev = p.dev;
        p.peer.put("deviceInstance", dev.instance());
        Changes.address(context, dev).ifPresent(a -> p.peer.put("address", ProbeReport.text(a.toString(),
                ProbeCommand.MAX_TEXT)));
        List<PropertyIdentifier> props = List.copyOf(IDENTITY.keySet());
        List<PropertyResult> r = Reads.batch(context, dev, props.stream().map(x -> Reads.ref(p.deviceObject, x))
                .toList());
        for (int i = 0; i < props.size(); i++) {
            String key = IDENTITY.get(props.get(i));
            switch (r.get(i).value().orElse(BACnetValue.Null.INSTANCE)) {
                case BACnetValue.BitString b -> p.services = Optional.of(b);
                case BACnetValue.Unsigned u when !key.isEmpty() && u.value() <= (key.equals("vendorId") ? 0xFFFF : 255) ->
                    p.peer.put(key, u.value());
                case BACnetValue.CharacterString c when !key.isEmpty() ->
                    p.peer.put(key, ProbeReport.text(c.text(), ProbeCommand.MAX_TEXT));
                default -> {
                }
            }
        }
    }

    // ---- the result ----------------------------------------------------------------------------------------------

    private static String says(WriteTarget t, Optional<Priority> level) {
        String at = Values.object(t.object()) + (t.name().isEmpty() ? "" : " (" + t.name() + ")") + ": ";
        String present = ProbeReport.text(Values.plain(t.present()), ProbeReport.MAX_VALUE);
        if (t.test().isEmpty()) {
            return at + t.why();
        }
        return at + "present value " + present + ", the run writes " + ProbeReport.text(Values.plain(t.test().get()),
                ProbeReport.MAX_VALUE) + (t.commandable() ? " at priority " + level.orElseThrow().level()
                + (level.get().level() == 16 ? "" : " and without a priority") + ", then relinquishes it"
                : ", then writes the present value back");
    }

    private void warn(List<NotRestored> left) {
        for (NotRestored n : left) {
            context.note("warning: NOT RESTORED: " + where(n) + ": " + n.reason());
        }
    }

    private static String where(NotRestored n) {
        if (!n.what().isEmpty()) {
            return Values.object(n.place().object()) + " " + n.what();
        }
        return Values.object(n.place().object()) + " present-value" + (n.place().slot() == 0 ? ", before the run: "
                + ProbeReport.text(Values.plain(n.before()), 60) : ", slot " + n.place().slot() + ", empty before the run");
    }

    private void report(DeviceProbe p, OutputFormat format, List<Check> checks, List<NotRestored> left,
            List<Json.Raw> anomalies, Optional<Priority> level, boolean stopped, Path out) {
        if (checks.isEmpty()) {
            checks.add(p.notApplicable("run", "a check runs", "the run stopped before the first check"));
        }
        Map<String, Object> limits = new LinkedHashMap<>();
        level.ifPresent(l -> limits.put("priority", l.level()));
        limits.put("stopped", stopped);
        limits.put("allowObjects", allowObjects);
        limits.put("allowFile", allowFile);
        limits.put("acknowledge", acknowledge != null);
        limits.put("timeSync", timeSync);
        limits.put("communicationControl", communicationControl);
        limits.put("backup", backup);
        limits.put("restore", restore);
        limits.put("restart", restart);
        Map<String, Object> report = ProbeReport.document(context, SCHEMA, limits, p, checks, anomalies);
        List<Object> list = new ArrayList<>();
        for (NotRestored n : left) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", Values.object(n.place().object()));
            if (n.what().isEmpty()) {
                m.put("slot", n.place().slot() == 0 ? null : n.place().slot());
                m.put("before", ProbeReport.text(Values.plain(n.before()), ProbeReport.MAX_VALUE));
                m.put("written", ProbeReport.text(Values.plain(n.written()), ProbeReport.MAX_VALUE));
            } else {
                m.put("what", ProbeReport.text(n.what(), 200));
            }
            m.put("reason", ProbeReport.text(n.reason(), 200));
            list.add(m);
        }
        report.put("notRestored", list);
        String json = Json.write(report, true);
        if (format == OutputFormat.JSON) {
            context.println(json);
        } else {
            ProbeReport.table(context, checks, anomalies.size());
            left.forEach(n -> context.println("NOT RESTORED: " + where(n) + ": " + n.reason()));
        }
        Path target = out != null ? out : context.host().directory().resolve(ProbeReport.fileName("probe-write",
                report));
        FileTransfer.writeLocal(target, (json + "\n").getBytes(StandardCharsets.UTF_8), force);
        ProbeReport.end(context, target, anomalies);
    }
}
