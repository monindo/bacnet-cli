package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.where;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.command.ProbeWriter.Undo;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The checks of {@code probe-write} that act on the whole device or that nothing can take back. Each one runs only with
 * its own option. The restart is the last one, because it can empty the priority slots. Not thread-safe.
 */
final class ProbeActionChecks {

    /** The largest file that the run writes back, in octets. */
    static final long MAX_FILE = 64L << 10;
    /** The largest backup of the run, in octets. */
    static final long MAX_BACKUP = 16L << 20;
    /** The drift that a device can have after a time synchronization, past the uncertainty of the measure. */
    private static final Duration MAX_DRIFT = Duration.ofSeconds(2);
    private static final Duration SETTLE = Duration.ofSeconds(3);
    private static final Duration POLL = Duration.ofMillis(500);
    /** How long a device that answers can take to show a sign of its restart. */
    private static final Duration RESTART_SIGN = Duration.ofSeconds(10);
    /** The longest wait for a device that restarts. */
    private static final Duration RESTART_WAIT = Duration.ofMinutes(3);
    private static final String UTC = "utc-time-synchronization";
    private static final String LOCAL = "time-synchronization";
    private static final String DCC = "device-communication-control";
    private static final String REINITIALIZE = "reinitialize-device";

    /** The options that the user gave. */
    record Options(boolean time, boolean communication, boolean restart, boolean backup, boolean restore) {

        /** Whether an option needs the password of the device. */
        boolean password() {
            return communication || restart || backup;
        }
    }

    /**
     * The alarm of {@code --acknowledge}.
     *
     * @param object the object of the event
     * @param transition 0 to-offnormal, 1 to-fault, 2 to-normal
     * @param summary what the device says about the event
     */
    record Alarm(ObjectIdentifier object, int transition, EventSummary summary) {
    }

    /**
     * A File object of {@code --object}.
     *
     * @param object the object
     * @param content its content before the run
     */
    record Copy(ObjectIdentifier object, FileTransfer.Content content) {
    }

    private final Context context;
    private final DeviceProbe p;
    private final ProbeWriter writer;
    private final SafetyGate gate;
    private final Options options;
    private final Optional<Alarm> alarm;
    private final List<Copy> files;
    private final Optional<SecretReference> reference;
    private final Passwords.Source password;
    private final Path backupDirectory;
    private Map<PropertyIdentifier, BACnetValue> identity = Map.of();
    /** Whether a backup or a restore did not end as it must: a restart can then do damage. */
    private volatile boolean open;

    /**
     * @param reference where the password comes from, for the plan: never the password
     * @param password gives the password for each request, also after the run stopped
     * @param backupDirectory where the run keeps the backup before a restore; it does not exist
     */
    ProbeActionChecks(Context context, DeviceProbe p, ProbeWriter writer, SafetyGate gate, Options options,
            Optional<Alarm> alarm, List<Copy> files, Optional<SecretReference> reference, Passwords.Source password,
            Path backupDirectory) {
        this.context = context;
        this.p = p;
        this.writer = writer;
        this.gate = gate;
        this.options = options;
        this.alarm = alarm;
        this.files = List.copyOf(files);
        this.reference = reference;
        this.password = password;
        this.backupDirectory = backupDirectory;
    }

    // ---- the plan ------------------------------------------------------------------------------------------------

    /** Each request that the checks can send. */
    List<Request> plan() {
        List<Request> out = new ArrayList<>();
        alarm.ifPresent(a -> out.add(acknowledgement(a)));
        for (Copy f : files) {
            out.add(copy(f));
            out.add(writer.action("atomic-write-file", Optional.of(f.object()), Map.of(), "empty " + Values.object(f.object())
                    + " and write its content from before, only if the write changes the content,"));
        }
        for (String service : List.of(UTC, LOCAL)) {
            if (options.time() && p.executes(service)) {
                out.add(time(service));
            }
        }
        if (options.communication() && p.executes(DCC)) {
            out.add(communication(CommunicationState.INITIATION_DISABLED));
            out.add(communication(CommunicationState.ENABLED));
        }
        if (options.backup() && p.executes(REINITIALIZE)) {
            out.add(reinitialize(ReinitializedState.START_BACKUP));
            out.add(reinitialize(ReinitializedState.END_BACKUP));
            if (options.restore()) {
                out.add(reinitialize(ReinitializedState.START_RESTORE));
                out.add(writer.action("atomic-write-file", Optional.empty(), Map.of(),
                        "write back each configuration file of the backup"));
                out.add(reinitialize(ReinitializedState.END_RESTORE));
                out.add(writer.action(REINITIALIZE, Optional.empty(), Map.of(),
                        "reinitialize: abort-restore, only after a failure,"));
            }
        }
        if (options.restart() && p.executes(REINITIALIZE)) {
            out.add(reinitialize(ReinitializedState.WARMSTART));
        }
        return out;
    }

    /** What the user must know before the confirmation, one line for each action. */
    List<String> warnings() {
        List<String> out = new ArrayList<>();
        alarm.ifPresent(a -> out.add(Values.object(a.object()) + ": the run acknowledges " + Events.TRANSITIONS.get(
                a.transition()) + ". Nothing can take this back."));
        for (Copy f : files) {
            out.add(Values.object(f.object()) + ": the run writes the same " + f.content().size() + " "
                    + f.content().unit() + " back");
        }
        if (options.time()) {
            out.add("the clock of the device gets the time of this computer. Nothing can take this back.");
        }
        if (options.communication()) {
            out.add("the device starts no communication of its own, such as alarms, for a moment: at most one minute");
        }
        if (options.backup()) {
            out.add("the device makes a backup: it can stop its normal operation until the end");
        }
        if (options.restore()) {
            out.add("THE RUN RESTORES THE CONFIGURATION of the device from this backup. A failure can leave the device "
                    + "without a configuration. The backup stays in " + backupDirectory);
        }
        if (options.restart()) {
            out.add("THE DEVICE RESTARTS: its outputs can move, and it can lose commands of other clients");
        }
        return out;
    }

    private Action acknowledgement(Alarm a) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("transition", Events.TRANSITIONS.get(a.transition()));
        fields.put("eventState", AckCommand.state(a.summary(), a.transition()).name());
        fields.put("timeStamp", Times.timeStamp(stamp(a)));
        fields.put("source", "bacnet-cli");
        return writer.action("acknowledge-alarm", Optional.of(a.object()), fields, "acknowledge "
                + Events.TRANSITIONS.get(a.transition()) + " of " + Values.object(a.object()));
    }

    private static TimeStamp stamp(Alarm a) {
        return a.summary().eventTimeStamps().get(a.transition());
    }

    private Action copy(Copy f) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("size", f.content().size());
        fields.put("access", f.content().record() ? "record" : "stream");
        fields.put("sha256", f.content().sha256());
        return writer.action("atomic-write-file", Optional.of(f.object()), fields, "write the same " + f.content().size()
                + " " + f.content().unit() + " back to " + Values.object(f.object()));
    }

    private Action time(String service) {
        return writer.action(service, Optional.empty(), Map.of(), service.equals(UTC) ? "UTC time synchronization"
                : "time synchronization");
    }

    private Action communication(CommunicationState state) {
        boolean enable = state == CommunicationState.ENABLED;
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("state", enable ? "enable" : "disable-initiation");
        fields.put("durationMinutes", enable ? null : 1);
        fields.put("password", Passwords.source(reference));
        return writer.action(DCC, Optional.empty(), fields, "communication control: "
                + (enable ? "enable" : "disable-initiation for 1 minute"));
    }

    private Action reinitialize(ReinitializedState state) {
        return ReinitCommand.request(context, p.dev, state, reference);
    }

    // ---- the checks ----------------------------------------------------------------------------------------------

    void run(List<Check> checks) throws InterruptedException {
        if (alarm.isPresent()) {
            checks.add(acknowledge(alarm.get()));
        }
        if (!files.isEmpty()) {
            checks.add(files());
        }
        if (options.time()) {
            // The local time last: a wrong UTC offset of the device then does not leave a wrong clock.
            checks.add(time("time-sync-utc", UTC));
            checks.add(time("time-sync-local", LOCAL));
        }
        if (options.communication()) {
            checks.add(communication());
        }
        if (options.backup()) {
            backup(checks);
        }
        if (options.restart()) {
            checks.add(restart());
        }
    }

    private Check acknowledge(Alarm a) throws InterruptedException {
        Tally c = new Tally(p, writer, "acknowledge-alarm", "after AcknowledgeAlarm, the device lists the transition as "
                + "acknowledged");
        String at = Values.object(a.object()) + " " + Events.TRANSITIONS.get(a.transition());
        LocalDateTime now = LocalDateTime.ofInstant(context.host().clock().instant(), ZoneId.systemDefault());
        Optional<BACnetException> e = writer.act(acknowledgement(a), Optional.empty(), () -> p.session.await(
                p.session.client().acknowledgeAlarm(p.dev, 0, a.object(), AckCommand.state(a.summary(),
                        a.transition()), stamp(a), "bacnet-cli",
                        new TimeStamp.OfDateTime(Times.date(now), Times.time(now)))));
        c.ran();
        if (e.isPresent()) {
            c.fail(at, "the acknowledgement failed", outcome(e.get()));
            return c.end("");
        }
        try {
            writer.count(1);
            Optional<EventSummary> after = Events.read(context, p.dev, new boolean[1]).stream()
                    .filter(s -> s.object().equals(a.object())).findFirst();
            boolean newer = after.isPresent() && !after.get().eventTimeStamps().get(a.transition()).equals(stamp(a));
            if (after.isPresent() && !newer && !Events.acknowledged(after.get().acknowledgedTransitions(),
                    a.transition())) {
                c.fail(at, "accepted, and the transition is still not acknowledged", Map.of("kind", "ok"));
            }
        } catch (BACnetException x) {
            c.fail(at, "the events cannot be read after the acknowledgement", outcome(x));
        }
        return c.end("");
    }

    // ---- files ---------------------------------------------------------------------------------------------------

    /** Before each request of a copy. */
    private void request() {
        if (p.isStopped()) {
            throw new CliException(ExitCode.INTERNAL, "stopped");
        }
        writer.count(1);
    }

    private Check files() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-file", "AtomicWriteFile takes the present content, and the file is the same "
                + "after it");
        long octets = 0;
        for (Copy f : files) {
            String at = where(f.object(), PropertyIdentifier.FILE_SIZE);
            try {
                if (changed(f)) {
                    c.skip(f.object(), "another client changed the content since the plan: the run does not write it");
                    continue;
                }
            } catch (BACnetException x) {
                c.fail(at, "the file cannot be read before the write", outcome(x));
                continue;
            }
            Undo undo = new Undo(f.object(), "the content of the file", () -> putBack(f));
            Optional<BACnetException> e = writer.act(copy(f), Optional.of(undo), () -> FileTransfer.put(context, p.dev,
                    f.object(), f.content(), () -> writer.count(1)));
            c.ran();
            if (e.isPresent() && DeviceProbe.error(e.get(), ErrorCode.FILE_ACCESS_DENIED,
                    ErrorCode.WRITE_ACCESS_DENIED)) {
                c.variant(at, "the device does not let this file be written", outcome(e.get()));
            } else if (e.isPresent()) {
                c.fail(at, "the write failed", outcome(e.get()));
            }
            try {
                FileTransfer.Content now = read(f, this::request);
                if (!now.sha256().equals(f.content().sha256())) {
                    c.fail(at, "the content is not the same after the write", Map.of("kind", "ok", "type", "file",
                            "value", now.size() + " " + now.unit()));
                }
                octets += f.content().local().length;
            } catch (BACnetException x) {
                c.fail(at, "the file cannot be read after the write", outcome(x));
            } catch (CliException x) {
                p.running();
                c.fail(at, "the file is larger after the write", Map.of("kind", "ok"));
            }
            writer.undo(undo);
        }
        c.facts.put("octets", octets);
        return c.end("");
    }

    private boolean changed(Copy f) throws BACnetException, InterruptedException {
        try {
            return !read(f, this::request).sha256().equals(f.content().sha256());
        } catch (CliException e) {
            p.running();
            return true; // larger
        }
    }

    private FileTransfer.Content read(Copy f, Runnable before) throws BACnetException, InterruptedException {
        return FileTransfer.read(context, p.dev, f.object(), f.content().record(), MAX_FILE * 2, before);
    }

    private Optional<String> putBack(Copy f) throws BACnetException, InterruptedException {
        Runnable count = () -> writer.count(1);
        String want = f.content().sha256();
        try {
            if (read(f, count).sha256().equals(want)) {
                return Optional.empty();
            }
        } catch (CliException e) {
            context.note("warning: " + Values.object(f.object()) + " is larger than before"); // written back below
        }
        Optional<String> failure = writer.back(copy(f), () -> FileTransfer.write(context, p.dev, f.object(), f.content(),
                count));
        try {
            if (read(f, count).sha256().equals(want)) {
                return Optional.empty();
            }
        } catch (CliException e) {
            return Optional.of("the file is larger than before the run");
        }
        return Optional.of("the content is not the one from before the run: " + failure.orElse("the device accepted the "
                + "restore, but did not apply it"));
    }

    // ---- the clock -----------------------------------------------------------------------------------------------

    private TimeSyncCommand.Drift drift() throws BACnetException, InterruptedException {
        p.running();
        writer.count(1);
        return TimeSyncCommand.drift(context, p.dev, false);
    }

    private static boolean right(TimeSyncCommand.Drift d) {
        return d.drift().abs().compareTo(MAX_DRIFT.plus(d.uncertainty())) <= 0;
    }

    private Check time(String name, String service) throws InterruptedException {
        String expected = "after the synchronization, the clock of the device is the one of this computer";
        if (!p.executes(service)) {
            return p.notApplicable(name, expected, "the device does not announce the service");
        }
        Tally c = new Tally(p, writer, name, expected);
        String at = where(p.deviceObject, PropertyIdentifier.LOCAL_TIME);
        try {
            TimeSyncCommand.Drift before = drift();
            Optional<BACnetException> e = writer.act(time(service), Optional.empty(), () -> {
                Instant now = context.host().clock().instant();
                p.session.await(service.equals(UTC) ? p.session.client().utcTimeSynchronization(p.dev, now)
                        : p.session.client().timeSynchronization(p.dev, TimeSyncCommand.deviceLocal(before, now)));
            });
            c.ran();
            if (e.isPresent()) {
                c.fail(at, "the request could not be sent", outcome(e.get()));
                return c.end("");
            }
            long end = System.nanoTime() + SETTLE.toNanos();
            p.pause(POLL);
            TimeSyncCommand.Drift after = drift();
            while (!right(after) && System.nanoTime() < end) {
                p.pause(POLL);
                after = drift();
            }
            c.facts.put("driftBeforeMs", before.drift().toMillis());
            c.facts.put("driftAfterMs", after.drift().toMillis());
            c.facts.put("zoneAssumed", after.zoneAssumed());
            if (!right(after)) {
                Map<String, Object> actual = Map.of("kind", "ok", "type", "time", "value", after.drift().toMillis()
                        + " ms of drift");
                if (after.zoneAssumed()) {
                    c.variant(at, "the clock is different, and the device gives no UTC offset", actual);
                } else {
                    c.fail(at, "the clock of the device does not follow", actual);
                }
            }
        } catch (BACnetException x) {
            c.fail(at, "the clock cannot be read", outcome(x));
        } catch (CliException x) {
            if (x.exitCode() == ExitCode.INTERNAL) {
                throw x; // the audit trail cannot be written: nothing more is sent
            }
            return p.end(name, expected, ProbeReport.text(x.getMessage(), 300), ProbeReport.NOT_APPLICABLE, Map.of(), 0);
        }
        return c.end("");
    }

    // ---- communication control, backup, restore, restart ------------------------------------------------------------

    /** Ends a check whose first request was refused: a missing password or function is not a fault. */
    private Check refused(Tally c, String what, BACnetException e) {
        String at = Values.object(p.deviceObject);
        if (DeviceProbe.error(e, ErrorCode.PASSWORD_FAILURE)) {
            c.skip(p.deviceObject, "the device refuses the password, or asks for one. Give it in the site profile or in "
                    + Passwords.ENV);
        } else if (DeviceProbe.error(e, ErrorCode.OPTIONAL_FUNCTIONALITY_NOT_SUPPORTED)) {
            c.skip(p.deviceObject, "the device does not have this function");
        } else if (e instanceof BACnetErrorException || e instanceof BACnetRejectException) {
            c.variant(at, "the device refuses " + what, outcome(e));
        } else {
            c.fail(at, what + " failed", outcome(e));
        }
        return c.end("");
    }

    private void control(CommunicationState state) throws BACnetException, InterruptedException {
        char[] secret = password.read();
        try {
            p.session.await(p.session.client().deviceCommunicationControl(p.dev, state,
                    state == CommunicationState.ENABLED ? null : Duration.ofMinutes(1), secret));
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
        }
    }

    private Check communication() throws InterruptedException {
        String expected = "a device whose initiation is disabled still answers, and takes enable";
        if (!p.executes(DCC)) {
            return p.notApplicable("communication-control", expected, "the device does not announce the service");
        }
        Tally c = new Tally(p, writer, "communication-control", expected);
        String at = Values.object(p.deviceObject);
        Undo undo = new Undo(p.deviceObject, "communication control: disable-initiation, for one minute at most",
                () -> writer.back(communication(CommunicationState.ENABLED), () -> control(CommunicationState.ENABLED)));
        Optional<BACnetException> e = writer.act(communication(CommunicationState.INITIATION_DISABLED),
                Optional.of(undo), () -> control(CommunicationState.INITIATION_DISABLED));
        if (e.isPresent()) {
            if (e.get() instanceof BACnetErrorException || e.get() instanceof BACnetRejectException) {
                writer.forget(undo);
            }
            return refused(c, "disable-initiation", e.get());
        }
        c.ran();
        try {
            writer.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.OBJECT_IDENTIFIER));
        } catch (BACnetException x) {
            c.fail(at, "the device does not answer a read when its initiation is disabled", outcome(x));
        }
        if (writer.undo(undo).isPresent()) {
            c.fail(at, "enable failed", writer.lastOutcome());
        }
        return c.end("");
    }

    private Backups.Procedure procedure(Optional<Action> always, Optional<Action> onFailure) {
        return new Backups.Procedure(context, gate, p.dev, password, () -> writer.count(1), always, onFailure);
    }

    /** Runs a procedure: the failure, or empty. A failure that is not an answer of the device is in the finding. */
    private Optional<BACnetException> run(Tally c, String what, Backups.Procedure proc, Backups.Body body)
            throws InterruptedException {
        try {
            proc.runWithoutHook(body);
            return Optional.empty();
        } catch (BACnetException e) {
            return Optional.of(e);
        } catch (CliException e) {
            p.running();
            if (e.exitCode() == ExitCode.INTERNAL) {
                throw e; // the audit trail cannot be written: nothing more is sent
            }
            c.fail(Values.object(p.deviceObject), what + " failed: " + e.getMessage(), Map.of("kind", "ok"));
            return Optional.empty();
        } finally {
            proc.unrecorded().ifPresent(writer::unrecorded); // the request that closed it has no audit line
        }
    }

    private void backup(List<Check> checks) throws InterruptedException {
        String expected = "after start-backup, the device gives each of its configuration files, then takes end-backup";
        String restores = "after start-restore, the device takes the files of its own backup, then end-restore";
        List<RestoreCommand.Item> items = new ArrayList<>();
        List<Map<String, Object>> saved = new ArrayList<>();
        Check done;
        if (!p.executes(REINITIALIZE) || !p.executes("atomic-read-file")) {
            done = p.notApplicable("backup", expected, "the device does not announce ReinitializeDevice and "
                    + "AtomicReadFile");
        } else {
            done = backup(expected, items, saved);
        }
        checks.add(done);
        if (!options.restore()) {
            return;
        }
        if (!done.outcome().equals(ProbeReport.PASS) || items.isEmpty()) {
            checks.add(p.notApplicable("restore", restores, "there is no complete backup to restore"));
            return;
        }
        Backups.manifest(context, p.dev, identity, saved, backupDirectory, false);
        context.note("the backup is in " + backupDirectory);
        checks.add(restore(restores, items));
    }

    private Check backup(String expected, List<RestoreCommand.Item> items, List<Map<String, Object>> saved)
            throws InterruptedException {
        Tally c = new Tally(p, writer, "backup", expected);
        long[] size = new long[1];
        Backups.Procedure proc = procedure(Optional.of(reinitialize(ReinitializedState.END_BACKUP)), Optional.empty());
        Undo undo = new Undo(p.deviceObject, "the backup state", proc::stopNow);
        writer.keep(undo);
        Optional<BACnetException> e = run(c, "the backup", proc, () -> {
            proc.check();
            identity = Backups.identity(context, p.dev);
            writer.count(1);
            proc.begin(reinitialize(ReinitializedState.START_BACKUP));
            proc.waitState(Backups.PERFORMING_BACKUP, Backups.BACKUP_FAILURE, Backups.seconds(identity.get(
                    PropertyIdentifier.BACKUP_PREPARATION_TIME)));
            proc.check();
            Backups.read(context, p.dev, Backups.configurationFiles(context, p.dev), MAX_BACKUP, proc::check, (f, x) -> {
                items.add(new RestoreCommand.Item(f, x, x.sha256()));
                size[0] += x.local().length;
                if (options.restore()) {
                    saved.add(Backups.save(backupDirectory, f, x, false));
                }
            });
        });
        Optional<String> problem = writer.undo(undo);
        if (problem.isPresent()) {
            open = true;
        }
        if (e.isPresent() && !proc.isStarted()) {
            problem.ifPresent(x -> c.fail(Values.object(p.deviceObject), x, outcome(e.get())));
            return refused(c, "start-backup", e.get());
        }
        c.ran();
        e.ifPresent(x -> c.fail(Values.object(p.deviceObject), "the backup stopped", outcome(x)));
        problem.ifPresent(x -> c.fail(Values.object(p.deviceObject), x, Map.of("kind", "ok")));
        c.facts.put("files", items.size());
        c.facts.put("octets", size[0]);
        return c.end("");
    }

    private Check restore(String expected, List<RestoreCommand.Item> items) throws InterruptedException {
        Tally c = new Tally(p, writer, "restore", expected);
        Backups.Procedure proc = procedure(Optional.empty(), Optional.of(reinitialize(
                ReinitializedState.ABORT_RESTORE)));
        AtomicBoolean idle = new AtomicBoolean(); // the device was idle after end-restore: the configuration is back
        Undo undo = new Undo(p.deviceObject, "the configuration", () -> {
            Optional<String> problem = proc.stopNow();
            if (!proc.isStarted()) {
                return problem;
            }
            if (idle.get() || proc.isEnded() && !proc.isFailed() && proc.idle()) {
                return Optional.empty();
            }
            // The directory first, and its name only: the report cuts a long text.
            return Optional.of("Use bacnet restore with the backup in " + backupDirectory.getFileName() + ": "
                    + (proc.isFailed() ? "the device reported a failure of the restore" : proc.isEnded()
                    ? "the device was not idle again after end-restore" : "the restore did not end")
                    + problem.map(x -> " (" + x + ")").orElse(""));
        });
        writer.keep(undo);
        List<String> notes = new ArrayList<>();
        Action start = reinitialize(ReinitializedState.START_RESTORE);
        Optional<BACnetException> e = run(c, "the restore", proc, () -> {
            proc.check();
            RestoreCommand.send(context, gate, proc, p.dev, start, reinitialize(ReinitializedState.END_RESTORE),
                    items, Backups.seconds(identity.get(PropertyIdentifier.RESTORE_PREPARATION_TIME)), notes);
            proc.waitState(Backups.IDLE, Backups.RESTORE_FAILURE, Backups.seconds(identity.get(
                    PropertyIdentifier.RESTORE_COMPLETION_TIME)));
            idle.set(true);
        });
        if (e.isPresent() && !proc.isStarted()) {
            writer.undo(undo).ifPresent(x -> {
                open = true;
                c.fail(Values.object(p.deviceObject), x, outcome(e.get()));
            });
            return refused(c, "start-restore", e.get());
        }
        c.ran();
        e.ifPresent(x -> c.fail(Values.object(p.deviceObject), "the restore stopped", outcome(x)));
        c.facts.put("files", items.size());
        if (!notes.isEmpty()) {
            c.facts.put("notes", notes.stream().limit(8).map(n -> ProbeReport.text(n, 200)).toList());
        }
        if (writer.undo(undo).isPresent()) {
            open = true;
        }
        return c.end("");
    }

    private Check restart() throws InterruptedException {
        String expected = "after a warm start, the device answers again, and Time_Of_Device_Restart is new";
        if (!p.executes(REINITIALIZE)) {
            return p.notApplicable("restart", expected, "the device does not announce ReinitializeDevice");
        }
        writer.count(1);
        DeviceProbe.Answer state = p.read(p.deviceObject, PropertyReference.of(PropertyIdentifier.BACKUP_AND_RESTORE_STATE));
        if (open || state.value().filter(Backups::running).isPresent()) {
            return p.notApplicable("restart", expected, "a backup or a restore of the device did not end: a restart could "
                    + "damage its configuration");
        }
        Tally c = new Tally(p, writer, "restart", expected);
        PropertyReference time = PropertyReference.of(PropertyIdentifier.TIME_OF_DEVICE_RESTART);
        DeviceProbe.Answer before = p.read(p.deviceObject, time);
        writer.count(1);
        Optional<BACnetException> e = writer.act(reinitialize(ReinitializedState.WARMSTART), Optional.empty(),
                () -> ReinitCommand.send(context, p.dev, ReinitializedState.WARMSTART, password));
        // Without an answer, the device can have restarted at once: only the wait below tells.
        boolean unanswered = e.filter(BACnetTimeoutException.class::isInstance).isPresent();
        if (e.isPresent() && !unanswered) {
            return refused(c, "a warm start", e.get());
        }
        c.ran();
        long start = System.nanoTime();
        boolean silent = false;
        boolean fresh = false;
        boolean answers = false;
        while (System.nanoTime() - start < RESTART_WAIT.toNanos()) {
            p.pause(POLL);
            writer.count(1);
            DeviceProbe.Answer now = p.read(p.deviceObject, time);
            answers = now.ok() || now.failure().filter(BACnetErrorException.class::isInstance).isPresent();
            silent |= !answers;
            fresh = now.ok() && before.ok() && !now.value().equals(before.value());
            if (answers && (fresh || silent || System.nanoTime() - start >= RESTART_SIGN.toNanos())) {
                break;
            }
        }
        c.facts.put("seconds", Duration.ofNanos(System.nanoTime() - start).toSeconds());
        c.facts.put("silent", silent);
        c.facts.put("newRestartTime", fresh);
        String at = where(p.deviceObject, time.property());
        if (!answers) {
            c.fail(at, "the device does not answer after the restart", Map.of("kind", "timeout"));
        } else if (unanswered && !fresh && !silent) {
            c.fail(at, "no answer to the warm start, and no sign of a restart", outcome(e.get()));
        } else if (unanswered) {
            c.variant(at, "the device restarts before it answers the request", outcome(e.get()));
        } else if (!fresh && before.ok()) {
            c.variant(at, silent ? "the device restarted, and the time of its restart is the same"
                    : "no sign of a restart: the device answers, and the time of its restart is the same", before.actual());
        }
        return c.end("");
    }
}
