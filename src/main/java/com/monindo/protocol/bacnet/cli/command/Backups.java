package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** What {@code backup} and {@code restore} share: the backup set on disk, the states, and the procedure. */
final class Backups {

    /** The schema of {@code backup.json}. */
    static final String SCHEMA = "bacnet-backup/1";
    /** The file that describes a backup set. */
    static final String MANIFEST = "backup.json";
    /** The default largest backup, all files together, in octets. */
    static final long MAX_SIZE = 64L << 20;
    /** The longest wait for a state, past the preparation or completion time of the device. */
    static final Duration EXTRA_WAIT = Duration.ofSeconds(60);
    /** The same after end-restore: the device can restart, and the client asks less often after some timeouts. */
    static final Duration RESTART_WAIT = Duration.ofMinutes(2);
    /** The longest wait for a state in all. */
    static final Duration MAX_WAIT = Duration.ofMinutes(15);
    /** The time between two reads of the state. */
    static final Duration POLL = Duration.ofSeconds(1);

    static final int IDLE = 0;
    /** The device prepares a backup. */
    static final int PREPARING_BACKUP = 1;
    static final int PERFORMING_BACKUP = 3;
    static final int PERFORMING_RESTORE = 4;
    static final int BACKUP_FAILURE = 5;
    static final int RESTORE_FAILURE = 6;

    private Backups() {
    }

    /** Refuses a directory that holds files, unless {@code --force} is given. */
    static void checkEmpty(Path dir, boolean force) {
        try {
            if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                throw new CliException(ExitCode.USAGE, dir + " is not a directory");
            }
            if (!force && BackupCommand.holdsFiles(dir)) {
                throw new CliException(ExitCode.USAGE, dir + " holds files: give --force to write into it");
            }
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, dir + " cannot be used: " + Text.oneLine(e.getMessage()));
        }
    }

    /** The properties of the Device object that a backup records, and the times of the procedures. */
    static Map<PropertyIdentifier, BACnetValue> identity(Context context, DeviceIdentifier dev)
            throws BACnetException, InterruptedException {
        ObjectIdentifier d = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        List<PropertyIdentifier> props = List.of(PropertyIdentifier.VENDOR_IDENTIFIER,
                PropertyIdentifier.DATABASE_REVISION, PropertyIdentifier.VENDOR_NAME, PropertyIdentifier.MODEL_NAME,
                PropertyIdentifier.FIRMWARE_REVISION, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION,
                PropertyIdentifier.BACKUP_PREPARATION_TIME, PropertyIdentifier.RESTORE_PREPARATION_TIME,
                PropertyIdentifier.RESTORE_COMPLETION_TIME);
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        props.forEach(p -> refs.add(Reads.ref(d, p)));
        Map<PropertyIdentifier, BACnetValue> out = new HashMap<>();
        for (PropertyResult r : Reads.batch(context, dev, refs)) {
            r.value().ifPresent(v -> out.put(r.reference().property(), v));
        }
        return out;
    }

    /** A time of the device, in seconds: 0 when it is not given. */
    static long seconds(BACnetValue v) {
        return v instanceof BACnetValue.Unsigned u ? Math.min(u.value(), MAX_WAIT.toSeconds()) : 0;
    }

    /** The File objects of Configuration_Files. */
    static List<ObjectIdentifier> configurationFiles(Context context, DeviceIdentifier dev)
            throws BACnetException, InterruptedException {
        ObjectIdentifier d = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        PropertyResult r = Reads.batch(context, dev, List.of(Reads.ref(d, PropertyIdentifier.CONFIGURATION_FILES)))
                .get(0);
        if (r.value().isEmpty()) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " gives no "
                    + "Configuration_Files" + r.error().map(e -> " (" + Reads.errorText(e) + ")").orElse(""));
        }
        return BackupCommand.files(r);
    }

    /** The name of the local file of a File object: {@code file-1.bin}, or {@code file-1.records.json}. */
    static String fileName(ObjectIdentifier file, boolean record) {
        return "file-" + file.instance() + (record ? ".records.json" : ".bin");
    }

    /** The key of a property in {@code backup.json}: {@code databaseRevision}. */
    static String key(PropertyIdentifier p) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : p.name().toCharArray()) {
            if (c == '-') {
                up = true;
            } else {
                sb.append(up ? Character.toUpperCase(c) : c);
                up = false;
            }
        }
        return sb.toString();
    }

    /** The name of a state of Backup_And_Restore_State. */
    static String state(long n) {
        return Names.of(Names.Kind.BACKUP_STATE, n).orElse("state " + n);
    }

    /** Whether a value of Backup_And_Restore_State says that a backup or a restore runs. */
    static boolean running(BACnetValue v) {
        return v instanceof BACnetValue.Enumerated e && e.value() >= PREPARING_BACKUP && e.value() <= PERFORMING_RESTORE;
    }

    /** Takes the content of one configuration file. */
    @FunctionalInterface
    interface Sink {
        void take(ObjectIdentifier file, FileTransfer.Content content);
    }

    /**
     * Reads the configuration files of a device that is in the backup state.
     *
     * @param files the File objects
     * @param max the most octets of all files together
     * @param before runs before each request; it can throw to stop
     * @param sink takes each content, after its read
     */
    static void read(Context context, DeviceIdentifier dev, List<ObjectIdentifier> files, long max,
            Runnable before, Sink sink) throws BACnetException, InterruptedException {
        long total = 0;
        int step = 0;
        for (ObjectIdentifier f : files) {
            context.host().progress().step("file", step++, files.size());
            before.run();
            FileTransfer.Content c = FileTransfer.read(context, dev, f, FileTransfer.recordAccess(context, dev, f),
                    max - total, before);
            total += c.record() ? c.records().stream().mapToLong(r -> r.length).sum() : c.octets().length;
            sink.take(f, c);
        }
    }

    /** Writes the local file of a configuration file; gives its entry of {@code backup.json}. */
    static Map<String, Object> save(Path dir, ObjectIdentifier file, FileTransfer.Content c, boolean force) {
        String name = fileName(file, c.record());
        FileTransfer.writeLocal(dir.resolve(name), c.local(), force);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("object", Values.object(file));
        m.put("access", c.record() ? "record" : "stream");
        m.put("size", c.size());
        m.put("sha256", c.sha256());
        m.put("file", name);
        return m;
    }

    /** Writes {@code backup.json}: it makes the set complete. */
    static void manifest(Context context, DeviceIdentifier dev, Map<PropertyIdentifier, BACnetValue> identity,
            List<Map<String, Object>> files, Path dir, boolean force) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schema", SCHEMA);
        manifest.put("device", dev.instance());
        manifest.put("time", Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString());
        for (PropertyIdentifier p : List.of(PropertyIdentifier.VENDOR_IDENTIFIER, PropertyIdentifier.DATABASE_REVISION)) {
            manifest.put(key(p), identity.get(p) instanceof BACnetValue.Unsigned u ? u.value() : null);
        }
        for (PropertyIdentifier p : List.of(PropertyIdentifier.VENDOR_NAME, PropertyIdentifier.MODEL_NAME,
                PropertyIdentifier.FIRMWARE_REVISION, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION)) {
            manifest.put(key(p), identity.get(p) instanceof BACnetValue.CharacterString s ? s.text() : null);
        }
        manifest.put("files", files);
        FileTransfer.writeLocal(dir.resolve(MANIFEST), (Json.write(manifest, true) + "\n")
                .getBytes(StandardCharsets.UTF_8), force);
    }

    /** A part of a procedure that sends requests. */
    @FunctionalInterface
    interface Body {
        void run() throws BACnetException, InterruptedException;
    }

    /**
     * A procedure of backup or restore: after it starts, a request that closes it goes to the device at the end, also
     * after a failure and on Ctrl+C. One thread runs it; the stop action of Ctrl+C runs in another.
     */
    static final class Procedure {
        private final Context context;
        private final SafetyGate gate;
        private final DeviceIdentifier dev;
        private final Passwords.Source password;
        private final Runnable request;
        private final Optional<Action> always;
        private final Optional<Action> onFailure;
        private final CountDownLatch stop = new CountDownLatch(1);
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Object closing = new Object();
        private final AtomicBoolean ended = new AtomicBoolean();
        private final AtomicBoolean failed = new AtomicBoolean();
        private final AtomicReference<String> problem = new AtomicReference<>();
        private final AtomicReference<CliException> unrecorded = new AtomicReference<>();

        /**
         * @param password gives the password of the device for each request
         * @param request runs before each request that reads the device; it can count them
         * @param always the request that ends the procedure in every case (end-backup), if any
         * @param onFailure the request that ends it after a failure (abort-restore), if any
         */
        Procedure(Context context, SafetyGate gate, DeviceIdentifier dev,
                Passwords.Source password, Runnable request, Optional<Action> always,
                Optional<Action> onFailure) {
            this.context = context;
            this.gate = gate;
            this.dev = dev;
            this.password = password;
            this.request = request;
            this.always = always;
            this.onFailure = onFailure;
        }

        /**
         * Sends the request that starts the procedure. From now on the procedure is closed at the end, also when the
         * request gets no answer or no audit line: only an answer that refuses it says that the device did not start.
         * A stop waits for the answer, so that the request that closes the procedure comes after this one.
         */
        void begin(Action start) throws BACnetException, InterruptedException {
            char[] secret = password.read(); // before the lock: it can ask the user
            try {
                synchronized (closing) {
                    check();
                    gate.send(start, a -> {
                        started.set(true);
                        try {
                            ReinitCommand.send(context, dev, ReinitializedStateHolder.of(start).state(), () -> secret);
                        } catch (BACnetErrorException | BACnetRejectException e) {
                            refused(start);
                            throw e;
                        } catch (BACnetAbortException e) {
                            if (e.fromServer()) {
                                refused(start);
                            }
                            throw e;
                        }
                    });
                }
            } finally {
                if (secret != null) {
                    Arrays.fill(secret, '\0');
                }
            }
        }

        /**
         * After a refusal of the first request. The device can have executed it, and refuse its repetition: its state
         * tells. The procedure can also be the one of another client, so nothing ends it.
         */
        private void refused(Action start) {
            started.set(false);
            long s = reported().orElse(IDLE);
            if (running(new BACnetValue.Enumerated(s))) {
                String text = "device " + dev.instance() + " refused " + start.fields().get("state") + ", and is in "
                        + Backups.state(s) + ": this run or another client started it";
                context.note("warning: " + text);
                problem.set(text);
            }
        }

        /**
         * Sends the request that ends the procedure in the body: end-restore. A stop waits for its answer, and closes the
         * procedure only when the device did not take it.
         */
        void end(Action end) throws BACnetException, InterruptedException {
            char[] secret = password.read();
            try {
                synchronized (closing) {
                    check();
                    try {
                        gate.send(end, a -> {
                            ReinitCommand.send(context, dev, ReinitializedStateHolder.of(end).state(),
                                    () -> secret == null ? null : secret.clone());
                            ended.set(true);
                            closed.set(true);
                        });
                    } catch (BACnetTimeoutException e) {
                        if (!idle()) {
                            throw e;
                        }
                        context.note("note: no answer to " + end.fields().get("state") + ", and the device is idle: it took "
                                + "the request");
                        ended.set(true);
                        closed.set(true);
                    }
                }
            } finally {
                if (secret != null) {
                    Arrays.fill(secret, '\0');
                }
            }
        }

        /** Whether the device started the procedure, or can have started it. */
        boolean isStarted() {
            return started.get();
        }

        /** Whether the device reported the failure of the procedure. */
        boolean isFailed() {
            return failed.get();
        }

        /** Whether the body closed the procedure itself. */
        boolean isEnded() {
            return ended.get();
        }

        /** The failure of the audit trail in the request that closed the procedure, if any. */
        Optional<CliException> unrecorded() {
            return Optional.ofNullable(unrecorded.get());
        }

        /** Before each request: throws when Ctrl+C stopped the procedure. */
        void check() {
            if (stop.getCount() == 0) {
                throw new CliException(ExitCode.INTERNAL, "stopped");
            }
            request.run();
        }

        /**
         * Runs the body, then the request that closes the procedure.
         *
         * @throws BACnetException the failure of the body, after the close
         */
        void run(Body body) throws BACnetException, InterruptedException {
            Runnable unhook = context.session().beforeStop(this::stop);
            try {
                runWithoutHook(body);
            } finally {
                unhook.run();
            }
        }

        /** The same as {@link #run}, for a command that calls {@link #stop} from its own stop action. */
        void runWithoutHook(Body body) throws BACnetException, InterruptedException {
            boolean failed = true;
            try {
                body.run();
                failed = false;
            } finally {
                close(failed);
            }
        }

        /**
         * Stops the procedure from another thread, and closes it on the device. Does nothing after the close.
         *
         * @return why the device did not take the request that closes the procedure, or empty
         */
        Optional<String> stopNow() {
            stop.countDown();
            synchronized (closing) { // another thread can wait for the answer of the first or of the last request
                if (started.get() && !closed.get()) {
                    stop();
                }
                return Optional.ofNullable(problem.get());
            }
        }

        private void stop() {
            stop.countDown();
            context.note("stopped: ending the procedure on the device");
            close(true);
        }

        private void close(boolean failed) {
            synchronized (closing) {
                if (!started.get() || closed.get()) {
                    return;
                }
                Optional<Action> a = failed && onFailure.isPresent() ? onFailure : always;
                if (a.isEmpty()) {
                    return;
                }
                closed.set(true);
                ReinitializedStateHolder s = ReinitializedStateHolder.of(a.get());
                AtomicBoolean taken = new AtomicBoolean();
                try {
                    gate.send(a.get(), x -> {
                        ReinitCommand.send(context, dev, s.state(), password);
                        taken.set(true);
                    });
                } catch (BACnetException e) {
                    context.note("warning: " + SafetyGate.describe(a.get()) + " failed: " + Failure.text(e));
                    if (!idle()) {
                        problem.set(a.get().summary() + " failed: " + ProbeReport.text(Failure.text(e), 120));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    problem.set(a.get().summary() + " got no answer before the stop");
                } catch (CliException e) {
                    context.note("warning: " + e.getMessage());
                    if (taken.get()) {
                        unrecorded.set(e);
                    } else {
                        problem.set(a.get().summary() + " was not sent");
                    }
                }
            }
        }

        /** Whether the device says that no procedure runs: it never started, or the answer of the close was lost. */
        boolean idle() {
            OptionalLong s = reported();
            return s.isPresent() && s.getAsLong() == IDLE;
        }

        /** Backup_And_Restore_State, or empty when it cannot be read. */
        private OptionalLong reported() {
            try {
                return Reads.batch(context, dev, List.of(Reads.ref(ObjectIdentifier.of(ObjectType.DEVICE, dev.instance()),
                        PropertyIdentifier.BACKUP_AND_RESTORE_STATE))).get(0).value().orElse(null)
                        instanceof BACnetValue.Enumerated e ? OptionalLong.of(e.value()) : OptionalLong.empty();
            } catch (BACnetException e) {
                return OptionalLong.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return OptionalLong.empty();
            }
        }

        /**
         * Waits until Backup_And_Restore_State is a state, at most the time of the device and a margin.
         *
         * @param want the state to wait for
         * @param failure the state of a failure
         * @param seconds the time that the device gives, in seconds
         * @throws CliException with {@link ExitCode#DEVICE_ERROR} when the device reports the failure, or does not
         *         reach the state in time
         */
        void waitState(int want, int failure, long seconds) throws BACnetException, InterruptedException {
            ObjectIdentifier d = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
            Duration limit = Duration.ofSeconds(seconds).plus(want == IDLE ? RESTART_WAIT : EXTRA_WAIT);
            if (limit.compareTo(MAX_WAIT) > 0) {
                limit = MAX_WAIT;
            }
            long end = System.nanoTime() + limit.toNanos();
            long last = -1;
            while (true) {
                check();
                PropertyResult r;
                try {
                    r = Reads.batch(context, dev, List.of(Reads.ref(d, PropertyIdentifier.BACKUP_AND_RESTORE_STATE)))
                            .get(0);
                } catch (BACnetTimeoutException | BACnetOverloadException e) {
                    // After end-restore, a device can restart to use its configuration. After some timeouts, the client
                    // sends nothing to it for a time, and fails at once.
                    if (want != IDLE) {
                        throw e;
                    }
                    if (System.nanoTime() >= end) {
                        throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " gives no answer for "
                                + limit.toSeconds() + " s");
                    }
                    if (stop.await(POLL.toNanos(), TimeUnit.NANOSECONDS)) {
                        check();
                    }
                    continue;
                }
                if (r.value().isEmpty()) {
                    if (r.error().filter(e -> e.errorClass().equals(ErrorClass.PROPERTY)
                            && e.errorCode().equals(ErrorCode.UNKNOWN_PROPERTY)).isPresent()) {
                        context.note("note: device " + dev.instance() + " has no Backup_And_Restore_State: waiting "
                                + seconds + " s, as it asks");
                        if (stop.await(seconds, TimeUnit.SECONDS)) {
                            check();
                        }
                        return;
                    }
                    throw new CliException(ExitCode.DEVICE_ERROR, "Backup_And_Restore_State of device "
                            + dev.instance() + " cannot be read (" + Reads.errorText(r.error().orElseThrow()) + ")");
                }
                long s = r.value().get() instanceof BACnetValue.Enumerated e ? e.value() : -1;
                if (s != last) {
                    context.trace("device " + dev.instance() + ": " + state(s));
                    last = s;
                }
                if (s == want) {
                    return;
                }
                if (s == failure) {
                    failed.set(true);
                    throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " reports "
                            + state(s));
                }
                long left = end - System.nanoTime();
                if (left <= 0) {
                    throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " is still in "
                            + state(s) + " after " + limit.toSeconds() + " s");
                }
                if (stop.await(Math.min(left, POLL.toNanos()), TimeUnit.NANOSECONDS)) {
                    check();
                }
            }
        }
    }

    /** The state of the ReinitializeDevice request of an action. */
    private record ReinitializedStateHolder(ReinitializedState state) {
        static ReinitializedStateHolder of(Action a) {
            Object name = a.fields().get("state");
            for (ReinitializedState s
                    : ReinitializedState.values()) {
                if (ReinitCommand.name(s).equals(name)) {
                    return new ReinitializedStateHolder(s);
                }
            }
            throw new IllegalArgumentException("not a ReinitializeDevice action: " + a.service());
        }
    }
}
