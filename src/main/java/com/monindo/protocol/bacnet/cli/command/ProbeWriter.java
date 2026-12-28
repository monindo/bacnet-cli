package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Sends the writes of {@code probe-write} through the safety gate, and takes them back. It keeps each place that it wrote:
 * a slot of a Priority_Array, or a Present_Value without slots. A place gets its state back only when it still holds
 * what the run wrote. Thread-safe: a write and a restore never run at the same time, so that the clean-up after Ctrl+C
 * sees each write.
 */
final class ProbeWriter {

    private static final PropertyReference PRESENT_VALUE = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
    /** How long a device has to apply a write that it accepted. */
    private static final Duration SETTLE = Duration.ofSeconds(3);
    private static final Duration POLL = Duration.ofMillis(200);

    /**
     * A place that a write changes.
     *
     * @param object the object
     * @param slot the slot of the Priority_Array, 1 to 16; 0 for the Present_Value of an object without slots
     */
    record Place(ObjectIdentifier object, int slot) {
    }

    /** What the run wrote to a place, until the state from before is back. */
    private static final class Written {
        private final WriteTarget target;
        private final List<BACnetValue> values = new ArrayList<>();
        /** The present value in another datatype: the device cannot round it. */
        private final List<BACnetValue> exact = new ArrayList<>();
        /** Whether a write got no answer, so that the device can still apply it later. */
        private boolean uncertain;

        Written(WriteTarget target) {
            this.target = target;
        }

        boolean wrote(BACnetValue now) {
            return values.stream().anyMatch(v -> WriteTarget.holds(now, v))
                    || exact.stream().anyMatch(v -> WriteTarget.equal(now, v));
        }

        BACnetValue last() {
            return values.isEmpty() ? exact.getLast() : values.getLast();
        }
    }

    /**
     * A place that does not have its state back.
     *
     * @param place the place
     * @param before the state before the run: NULL for a slot
     * @param written the last value that the run wrote
     * @param reason why it was left
     * @param what what is left, when it is not a value: such as {@code the new object}; else empty
     */
    record NotRestored(Place place, BACnetValue before, BACnetValue written, String reason, String what) {
    }

    /** Takes back what a service did. */
    @FunctionalInterface
    interface Back {
        /**
         * Reads the state, and takes the change back if it is there.
         *
         * @return why the state is not the one from before, or empty when it is
         */
        Optional<String> run() throws BACnetException, InterruptedException;
    }

    /**
     * What takes back a service that is not a write of a value.
     *
     * @param object the object that the service changed
     * @param what what it changed, for the list of what is not restored
     * @param back takes it back; it can run more than once
     */
    record Undo(ObjectIdentifier object, String what, Back back) {
    }

    /**
     * What an object holds.
     *
     * @param present the Present_Value
     * @param slots the slots; empty when the object is not commandable
     */
    record State(BACnetValue present, List<BACnetValue> slots) {
    }

    /**
     * A write that the device must refuse: the present value in another datatype.
     *
     * @param target the object
     * @param slot the slot that the write would change
     * @param value the value
     */
    record Refused(WriteTarget target, int slot, BACnetValue value) {
    }

    /** Sends one service. */
    @FunctionalInterface
    interface Service {
        void send() throws BACnetException, InterruptedException;
    }

    private final Context context;
    private final DeviceProbe p;
    private final SafetyGate gate;
    private final Optional<BACnetAddress> address;
    private final AtomicInteger requests = new AtomicInteger();
    private final Object lock = new Object();
    /** Never counted down: a restore also waits after the run stopped. */
    private final CountDownLatch never = new CountDownLatch(1);
    /** Guarded by {@link #lock}. */
    private final Map<Place, Written> places = new LinkedHashMap<>();
    /** What {@link #finish()} takes back, the last first. Guarded by {@link #lock}. */
    private final List<Undo> undos = new ArrayList<>();
    /** The failure of the last request that took something back. Guarded by {@link #lock}. */
    private Optional<BACnetException> lastFailure = Optional.empty();
    /** The failure of the audit trail in a request that took something back: no check sends more. */
    private volatile Optional<CliException> unrecorded = Optional.empty();
    /** Guarded by {@link #lock}. */
    private Optional<List<NotRestored>> finished = Optional.empty();

    ProbeWriter(Context context, DeviceProbe p, SafetyGate gate) {
        this.context = context;
        this.p = p;
        this.gate = gate;
        this.address = Changes.address(context, p.dev);
    }

    /** The number of requests until now. */
    int requests() {
        return requests.get();
    }

    /** The write of a Present_Value, for the plan and the audit trail. */
    Change change(WriteTarget t, BACnetValue value, Optional<Priority> priority) {
        return new Change(p.dev, address, t.object(), PRESENT_VALUE, priority, Optional.of(t.present()), value);
    }

    /** The request that takes a write back: a relinquish of the slot, or the value before. */
    Change back(WriteTarget t, int slot, BACnetValue now) {
        return new Change(p.dev, address, t.object(), PRESENT_VALUE, slot == 0 ? Optional.empty()
                : Optional.of(Priority.of(slot)), Optional.of(now), slot == 0 ? t.present() : BACnetValue.Null.INSTANCE);
    }

    /** Another service, for the plan and the audit trail. */
    Action action(String service, Optional<ObjectIdentifier> object, Map<String, Object> fields, String summary) {
        return new Action(p.dev, address, service, object, fields, summary);
    }

    /** Before each request of a check: fails when the run stopped, or when a request is not in the audit trail. */
    private void ready() throws InterruptedException {
        p.running();
        if (unrecorded.isPresent()) {
            throw unrecorded.get();
        }
    }

    /** Keeps the failure of the audit trail; the clean-up goes on. */
    void unrecorded(CliException e) {
        context.note("warning: " + e.getMessage());
        unrecorded = Optional.of(e);
    }

    /** Whether a request of the run is not in the audit trail. */
    boolean isUnrecorded() {
        return unrecorded.isPresent();
    }

    /**
     * Reads a place just before a write: another client can have changed it since the plan.
     *
     * @return why the run must not write there, or empty when the place has its state from before
     */
    Optional<String> changed(WriteTarget t, int slot) throws BACnetException, InterruptedException {
        ready();
        BACnetValue now = read(t.object(), reference(slot));
        if (WriteTarget.same(now, before(t, slot))) {
            return Optional.empty();
        }
        String why = "another client changed " + (slot == 0 ? "the value" : "slot " + slot) + " to "
                + ProbeReport.text(Values.plain(now), 40) + " since the plan: the run does not write there";
        context.note("warning: " + Values.object(t.object()) + ": " + why);
        return Optional.of(why);
    }

    private static PropertyReference reference(int slot) {
        return slot == 0 ? PRESENT_VALUE : PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, slot);
    }

    private static BACnetValue before(WriteTarget t, int slot) {
        return slot == 0 ? t.present() : BACnetValue.Null.INSTANCE;
    }

    /**
     * Writes a Present_Value. Call {@link #changed} before it.
     *
     * @param t the object
     * @param value the value
     * @param priority the priority, or empty for a write without one
     * @param slot the slot that the write changes; 0 for an object without slots
     * @return the failure, or empty when the device accepted the write
     * @throws InterruptedException when the run stops
     */
    Optional<BACnetException> write(WriteTarget t, BACnetValue value, Optional<Priority> priority, int slot)
            throws InterruptedException {
        synchronized (lock) {
            ready();
            return answered(List.of(note(t, slot, value)), send(change(t, value, priority)), true);
        }
    }

    /**
     * Writes a property that must refuse the write, with the value that it has. There is nothing to take back.
     *
     * @return the failure, or empty when the device accepted the write
     */
    Optional<BACnetException> writeSame(ObjectIdentifier o, PropertyIdentifier prop, BACnetValue value)
            throws InterruptedException {
        return writeSame(o, PropertyReference.of(prop), value);
    }

    /** The same, for one element of an array. */
    Optional<BACnetException> writeSame(ObjectIdentifier o, PropertyReference prop, BACnetValue value)
            throws InterruptedException {
        synchronized (lock) {
            ready();
            return send(same(o, prop, value));
        }
    }

    /** The write of {@link #writeSame}. */
    Change same(ObjectIdentifier o, PropertyIdentifier prop, BACnetValue value) {
        return same(o, PropertyReference.of(prop), value);
    }

    /** The write of a value that a property or an element holds. */
    Change same(ObjectIdentifier o, PropertyReference prop, BACnetValue value) {
        return new Change(p.dev, address, o, prop, Optional.empty(), Optional.of(value), value);
    }

    /** The write that gives a property its value from before. */
    Change restoring(ObjectIdentifier o, PropertyReference prop, BACnetValue now, BACnetValue value) {
        return new Change(p.dev, address, o, prop, Optional.empty(), Optional.of(now), value);
    }

    /**
     * Sends another service that writes to some objects.
     *
     * @param action the request, for the audit trail
     * @param changed the objects, each with the slot that the service changes, and that get their test value
     * @param same an object that gets its present value in another datatype, if any
     * @param confirmed whether the device answers the service
     * @param service sends it
     * @return the failure, or empty when the device accepted the request
     */
    Optional<BACnetException> send(Action action, Map<WriteTarget, Integer> changed, Optional<Refused> same,
            boolean confirmed, Service service) throws InterruptedException {
        synchronized (lock) {
            ready();
            List<Written> written = new ArrayList<>();
            changed.forEach((t, slot) -> written.add(note(t, slot, t.test().orElseThrow())));
            same.ifPresent(r -> written.add(note(r.target(), r.slot(), r.value())));
            return answered(written, sendNow(action, service), confirmed);
        }
    }

    /** After a request: without an answer, the device can still execute it later. */
    private static Optional<BACnetException> answered(List<Written> written, Optional<BACnetException> e,
            boolean confirmed) {
        if (!confirmed || e.filter(x -> !(x instanceof BACnetErrorException || x instanceof BACnetRejectException))
                .isPresent()) {
            written.forEach(w -> w.uncertain = true);
        }
        return e;
    }

    private Optional<BACnetException> sendNow(Action action, Service service) throws InterruptedException {
        requests.incrementAndGet();
        try {
            gate.send(action, a -> {
                context.trace(SafetyGate.describe(a));
                service.send();
            });
            return Optional.empty();
        } catch (BACnetException e) {
            return Optional.of(e);
        }
    }

    /**
     * Sends a service that is not a write of a value.
     *
     * @param action the request, for the audit trail
     * @param undo takes it back at the end, also when the request gets no answer; empty when nothing can
     * @param service sends it
     * @return the failure, or empty when the device accepted the request
     */
    Optional<BACnetException> act(Action action, Optional<Undo> undo, Service service) throws InterruptedException {
        synchronized (lock) {
            ready();
            undo.ifPresent(this::add);
            return sendNow(action, service);
        }
    }

    /** Keeps what to take back at the end, before the first request that needs it. */
    void keep(Undo undo) throws InterruptedException {
        synchronized (lock) {
            ready();
            add(undo);
        }
    }

    private void add(Undo undo) {
        if (!undos.contains(undo)) {
            undos.add(undo);
        }
    }

    /** Forgets what to take back: the device refused the request, or the state is back. */
    void forget(Undo undo) {
        synchronized (lock) {
            undos.remove(undo);
        }
    }

    /**
     * Takes back a service now. What cannot be taken back is tried again by {@link #finish()}.
     *
     * @return why the state is not the one from before, or empty when it is
     */
    Optional<String> undo(Undo undo) throws InterruptedException {
        synchronized (lock) {
            if (finished.isPresent()) {
                return Optional.of("the run stopped");
            }
            Optional<String> reason = run(undo);
            if (reason.isEmpty()) {
                undos.remove(undo);
            }
            return reason;
        }
    }

    private Optional<String> run(Undo undo) throws InterruptedException {
        lastFailure = Optional.empty();
        try {
            return undo.back().run();
        } catch (BACnetException e) {
            lastFailure = Optional.of(e);
            return Optional.of("the device cannot be read: " + ProbeReport.text(Failure.text(e), 120));
        }
    }

    /** The outcome of the last {@link #undo}, for a finding. */
    Map<String, Object> lastOutcome() {
        synchronized (lock) {
            return lastFailure.map(ProbeReport::outcome).orElse(Map.of("kind", "ok"));
        }
    }

    /** For a {@link Back}: sends a request that takes a change back, also after the run stopped. */
    Optional<String> back(Action action, Service service) throws InterruptedException {
        synchronized (lock) {
            try {
                return failed(sendNow(action, service));
            } catch (CliException e) {
                unrecorded(e); // sent, but the audit trail failed: the next read tells
                return Optional.empty();
            }
        }
    }

    /** For a {@link Back}: writes a value that a property held before. */
    Optional<String> back(Change change) throws InterruptedException {
        synchronized (lock) {
            try {
                return failed(send(change));
            } catch (CliException e) {
                unrecorded(e);
                return Optional.empty();
            }
        }
    }

    private Optional<String> failed(Optional<BACnetException> e) {
        synchronized (lock) {
            lastFailure = e;
        }
        return e.map(x -> "the restore failed: " + ProbeReport.text(Failure.text(x), 120));
    }

    /** Counts requests that another class sends. */
    void count(int n) {
        requests.addAndGet(n);
    }

    /** Before the request: a write without an answer counts as sent. */
    private Written note(WriteTarget t, int slot, BACnetValue value) {
        Written w = places.computeIfAbsent(new Place(t.object(), slot), k -> new Written(t));
        (t.test().filter(value::equals).isPresent() ? w.values : w.exact).add(value);
        return w;
    }

    private Optional<BACnetException> send(Change change) throws InterruptedException {
        requests.incrementAndGet();
        Session session = context.session();
        try {
            gate.send(change, c -> {
                context.trace("WriteProperty " + SafetyGate.describe(c));
                session.await(c.priority().isPresent() ? session.client().writeProperty(c.device(), c.object(),
                        c.property(), c.value(), c.priority().get()) : session.client().writeProperty(c.device(),
                        c.object(), c.property(), c.value()));
            });
            return Optional.empty();
        } catch (BACnetException e) {
            return Optional.of(e);
        }
    }

    /** Reads a property, also after the run stopped. */
    BACnetValue read(ObjectIdentifier o, PropertyReference ref) throws BACnetException, InterruptedException {
        requests.incrementAndGet();
        Session session = context.session();
        return session.await(session.client().readProperty(p.dev, o, ref));
    }

    /** Reads the Present_Value and the slots of an object. */
    State state(WriteTarget t) throws BACnetException, InterruptedException {
        BACnetValue present = read(t.object(), PRESENT_VALUE);
        return new State(present, t.commandable() ? Values.elements(read(t.object(),
                PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY))) : List.of());
    }

    /** Reads an object until it holds what the check expects, for a few seconds; gives the last state. */
    State settle(WriteTarget t, Predicate<State> expected) throws BACnetException, InterruptedException {
        long end = System.nanoTime() + SETTLE.toNanos();
        while (true) {
            p.running();
            State s = state(t);
            if (expected.test(s) || System.nanoTime() >= end) {
                return s;
            }
            p.pause(POLL);
        }
    }

    /**
     * Takes back what the run wrote to one place.
     *
     * @return why the place does not have its state back, or empty when it has
     */
    Optional<String> restore(WriteTarget t, int slot) throws InterruptedException {
        synchronized (lock) {
            return finished.isPresent() ? Optional.of("the run stopped") : takeBack(new Place(t.object(), slot));
        }
    }

    /**
     * Ends the run: checks each place that the run wrote, and takes back what is left. The first caller does it; no write
     * is possible after it.
     *
     * @return the places that do not have their state back
     */
    List<NotRestored> finish() {
        p.stop();
        synchronized (lock) {
            if (finished.isEmpty()) {
                List<NotRestored> left = new ArrayList<>();
                for (Undo u : List.copyOf(undos).reversed()) {
                    Optional<String> reason;
                    try {
                        reason = run(u);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        reason = Optional.of("interrupted");
                    }
                    reason.ifPresent(r -> left.add(new NotRestored(new Place(u.object(), 0), BACnetValue.Null.INSTANCE,
                            BACnetValue.Null.INSTANCE, r, u.what())));
                }
                new LinkedHashMap<>(places).forEach((place, w) -> {
                    Optional<String> reason;
                    try {
                        reason = takeBack(place);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        reason = Optional.of("interrupted");
                    }
                    reason.ifPresent(r -> left.add(new NotRestored(place, before(w.target, place.slot()),
                            w.last(), r, "")));
                });
                finished = Optional.of(List.copyOf(left));
            }
            return finished.get();
        }
    }

    /** Takes a place back, then forgets it: what comes there later is of another client. */
    private Optional<String> takeBack(Place place) throws InterruptedException {
        Written w = places.get(place);
        if (w == null) {
            return Optional.empty();
        }
        Optional<String> reason = takeBack(place, w);
        if (reason.isEmpty() && !w.uncertain) {
            places.remove(place);
        }
        return reason;
    }

    private Optional<String> takeBack(Place place, Written w) throws InterruptedException {
        WriteTarget t = w.target;
        PropertyReference ref = reference(place.slot());
        BACnetValue before = before(t, place.slot());
        try {
            BACnetValue now = read(t.object(), ref);
            if (WriteTarget.same(now, before)) {
                return Optional.empty();
            }
            if (!w.wrote(now)) {
                return Optional.of("it holds " + ProbeReport.text(Values.plain(now), 40) + ", which this run did not "
                        + "write: it was left");
            }
            Optional<BACnetException> failure;
            try {
                failure = send(back(t, place.slot(), now));
            } catch (CliException e) {
                unrecorded(e); // sent, but the audit trail failed: the read below tells
                failure = Optional.empty();
            }
            BACnetValue after = read(t.object(), ref);
            long end = System.nanoTime() + SETTLE.toNanos();
            while (failure.isEmpty() && !WriteTarget.same(after, before) && System.nanoTime() < end) {
                if (never.await(POLL.toNanos(), TimeUnit.NANOSECONDS)) {
                    break;
                }
                after = read(t.object(), ref);
            }
            if (WriteTarget.same(after, before)) {
                return Optional.empty();
            }
            return Optional.of(failure.map(f -> "the restore failed: " + ProbeReport.text(Failure.text(f), 120))
                    .orElse("the device accepted the restore, but did not apply it"));
        } catch (BACnetException e) {
            return Optional.of("the device cannot be read: " + ProbeReport.text(Failure.text(e), 120));
        }
    }
}
