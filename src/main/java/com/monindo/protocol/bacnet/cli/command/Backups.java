package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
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
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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
    /** The longest wait for a state in all. */
    static final Duration MAX_WAIT = Duration.ofMinutes(15);
    /** The time between two reads of the state. */
    static final Duration POLL = Duration.ofSeconds(1);

    static final int IDLE = 0;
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
        private final List<? extends Request> plan;
        private final DeviceIdentifier dev;
        private final Optional<SecretReference> ref;
        private final Optional<Action> always;
        private final Optional<Action> onFailure;
        private final CountDownLatch stop = new CountDownLatch(1);
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Object closing = new Object();

        /**
         * @param always the request that ends the procedure in every case (end-backup), if any
         * @param onFailure the request that ends it after a failure (abort-restore), if any
         */
        Procedure(Context context, SafetyGate gate, List<? extends Request> plan, DeviceIdentifier dev,
                Optional<SecretReference> ref, Optional<Action> always,
                Optional<Action> onFailure) {
            this.context = context;
            this.gate = gate;
            this.plan = plan;
            this.dev = dev;
            this.ref = ref;
            this.always = always;
            this.onFailure = onFailure;
        }

        /** Records that the device took the first request: from now on, the procedure is closed at the end. */
        void started() {
            started.set(true);
        }

        /** Marks the procedure as closed by the body: end-restore was sent. */
        void closedByBody() {
            closed.set(true);
        }

        /** Throws when Ctrl+C stopped the procedure. */
        void check() {
            if (stop.getCount() == 0) {
                throw new CliException(ExitCode.INTERNAL, "stopped");
            }
        }

        /**
         * Runs the body, then the request that closes the procedure.
         *
         * @throws BACnetException the failure of the body, after the close
         */
        void run(Body body) throws BACnetException, InterruptedException {
            Runnable unhook = context.session().beforeStop(() -> {
                stop.countDown();
                context.note("stopped: ending the procedure on the device");
                close(true);
            });
            boolean failed = true;
            try {
                body.run();
                failed = false;
            } finally {
                close(failed);
                unhook.run();
            }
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
                try {
                    gate.send(a.get(), plan, x -> ReinitCommand.send(context, dev, s.state(), ref));
                } catch (BACnetException e) {
                    context.note("warning: " + SafetyGate.describe(a.get()) + " failed: " + Failure.text(e));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (CliException e) {
                    context.note("warning: " + e.getMessage());
                }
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
            Duration limit = Duration.ofSeconds(seconds).plus(EXTRA_WAIT);
            if (limit.compareTo(MAX_WAIT) > 0) {
                limit = MAX_WAIT;
            }
            long end = System.nanoTime() + limit.toNanos();
            long last = -1;
            while (true) {
                check();
                PropertyResult r = Reads.batch(context, dev, List.of(Reads.ref(d,
                        PropertyIdentifier.BACKUP_AND_RESTORE_STATE))).get(0);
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
