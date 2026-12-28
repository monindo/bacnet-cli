package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.ok;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.where;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.command.ProbeWriter.Undo;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The checks of {@code probe-write --allow-objects}: they create objects and delete them again, add a destination to a
 * Notification Class and remove it, and write a schedule back with the values that it has. They delete only objects that
 * this run created. Not thread-safe.
 */
final class ProbeObjectChecks {

    /** The types that the run tries to create, until the device takes one. */
    static final List<ObjectType> TYPES = List.of(ObjectType.ANALOG_VALUE, ObjectType.BINARY_VALUE);
    /** The destination of the list check: an address of the documentation, which reaches nobody. */
    static final Recipient RECIPIENT = Recipients.parse("192.0.2.1").orElseThrow();
    private static final long FIRST_PROCESS = 999;
    private static final Datatype<List<Destination>> DESTINATIONS = Datatypes.listOf(Destination.TYPE);
    private static final PropertyReference RECIPIENTS = PropertyReference.of(PropertyIdentifier.RECIPIENT_LIST);
    private static final PropertyReference WEEK = PropertyReference.of(PropertyIdentifier.WEEKLY_SCHEDULE);
    private static final PropertyReference DAY = PropertyReference.of(PropertyIdentifier.WEEKLY_SCHEDULE, 1);
    private static final PropertyReference NAME = PropertyReference.of(PropertyIdentifier.OBJECT_NAME);
    private static final PropertyReference IDENTIFIER = PropertyReference.of(PropertyIdentifier.OBJECT_IDENTIFIER);

    /**
     * A Notification Class of {@code --object}.
     *
     * @param object the object
     * @param before its Recipient_List before the run
     * @param entry the destination that the run adds: no transition, so that the device sends nothing to it
     */
    record Notifier(ObjectIdentifier object, List<Destination> before, Destination entry) {

        /** Chooses a destination that the list does not have. */
        static Notifier of(ObjectIdentifier object, BACnetValue list) throws BACnetException {
            List<Destination> before = DESTINATIONS.decode(list);
            long process = FIRST_PROCESS;
            while (true) {
                long n = process;
                if (before.stream().noneMatch(d -> d.recipient().equals(RECIPIENT) && d.processIdentifier() == n)) {
                    break;
                }
                process++;
            }
            return new Notifier(object, List.copyOf(before), new Destination(
                    new DaysOfWeek(true, true, true, true, true, true, true), new BACnetValue.Time(0, 0, 0, 0),
                    new BACnetValue.Time(23, 59, 59, 99), RECIPIENT, process, false,
                    new EventTransitions(false, false, false)));
        }

        /** The destinations of a list that the run added, also when the device changed a field. */
        List<Destination> added(List<Destination> list) {
            return list.stream().filter(d -> d.recipient().equals(entry.recipient())
                    && d.processIdentifier() == entry.processIdentifier()).toList();
        }

        /** Whether the other destinations of a list are those from before the run. */
        boolean othersKept(List<Destination> list) {
            List<Destination> others = new ArrayList<>(list);
            others.removeAll(added(list));
            return new HashSet<>(others).equals(new HashSet<>(before));
        }
    }

    /**
     * A Schedule of {@code --object}.
     *
     * @param object the object
     * @param week its Weekly_Schedule before the run
     * @param monday the first element of it
     */
    record Weekly(ObjectIdentifier object, BACnetValue week, BACnetValue monday) {
    }

    /** What the device did with one creation. */
    private record Creation(Optional<ObjectIdentifier> made, Optional<BACnetException> failure) {
    }

    private final DeviceProbe p;
    private final ProbeWriter writer;
    private final Set<ObjectIdentifier> before;
    private final List<Notifier> notifiers;
    private final List<Weekly> schedules;
    /** The objects that the answers of this run named; the clean-up reads it in another thread. */
    private final Set<ObjectIdentifier> mine = ConcurrentHashMap.newKeySet();
    /** Looks for new objects that no answer named: after a repeated request, the device can have made two. */
    private final Undo unnamed;
    /** The name of the object that the run creates with initial values. */
    private final String name = "bacnet-cli check " + Long.toHexString(System.nanoTime() & 0xFFFFFF);

    /**
     * @param before the objects of the device before the run: none of them is ever deleted
     */
    ProbeObjectChecks(DeviceProbe p, ProbeWriter writer, List<ObjectIdentifier> before, List<Notifier> notifiers,
            List<Weekly> schedules) {
        this.p = p;
        this.writer = writer;
        this.before = Set.copyOf(before);
        this.notifiers = List.copyOf(notifiers);
        this.schedules = List.copyOf(schedules);
        this.unnamed = new Undo(p.deviceObject, "the new objects of the device", this::unnamed);
    }

    // ---- the plan ------------------------------------------------------------------------------------------------

    /** Each request that the checks can send, with the ones that take a change back. */
    List<Request> plan() {
        List<Request> out = new ArrayList<>();
        if (p.executes("create-object") && p.executes("delete-object")) {
            String type = TYPES.get(0).name();
            out.add(create(TYPES.get(0), Optional.empty(), List.of()));
            out.add(create(TYPES.get(0), Optional.of(free(TYPES.get(0))), List.of()));
            out.add(create(TYPES.get(0), Optional.empty(), initial(TYPES.get(0))));
            out.add(writer.action("delete-object", Optional.empty(), Map.of("type", type),
                    "delete each object that this run created"));
            out.add(writer.action("create-object", Optional.empty(), Map.of("type", TYPES.get(1).name()),
                    "make the same creations with the type " + TYPES.get(1).name() + ", only if the device creates no "
                            + type + ","));
        }
        for (Notifier n : notifiers) {
            if (p.executes("add-list-element") && p.executes("remove-list-element")) {
                out.add(element(n, false, List.of(n.entry())));
                out.add(element(n, true, List.of(n.entry())));
                out.add(writer.action("write-property", Optional.of(n.object()), Map.of(), "write " + RECIPIENTS.property()
                        .name() + " of " + Values.object(n.object()) + " without this destination, only if the device does "
                        + "not remove it,"));
            }
        }
        for (Weekly w : schedules) {
            out.add(writer.same(w.object(), WEEK, w.week()));
            out.add(writer.same(w.object(), DAY, w.monday()));
            out.add(writer.action("write-property", Optional.of(w.object()), Map.of(), "write the week from before to "
                    + Values.object(w.object()) + ", only if a write changes it,"));
        }
        return out;
    }

    private Action create(ObjectType type, Optional<ObjectIdentifier> id, List<PropertyValue> values) {
        Map<String, Object> shown = new LinkedHashMap<>();
        values.forEach(v -> shown.put(v.reference().property().name(), Values.json(v.value())));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("type", type.name());
        fields.put("instance", id.map(ObjectIdentifier::instance).orElse(null));
        fields.put("values", shown);
        return writer.action("create-object", id, fields, "create " + id.map(Values::object).orElse("an object of type "
                + type.name()) + (values.isEmpty() ? "" : " with " + values.size() + " initial values"));
    }

    private Action element(Notifier n, boolean removal, List<Destination> elements) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("property", RECIPIENTS.property().name());
        fields.put("elements", elements.stream().map(d -> (Object) (Recipients.text(d.recipient()) + " process "
                + d.processIdentifier())).toList());
        return writer.action(removal ? "remove-list-element" : "add-list-element", Optional.of(n.object()), fields,
                (removal ? "remove the destination " : "add the destination ") + Recipients.text(RECIPIENT)
                        + ", which gets no event, " + (removal ? "from " : "to ") + Values.object(n.object()));
    }

    /** An identifier that no object of the device had before the run. */
    private ObjectIdentifier free(ObjectType type) {
        int n = before.stream().filter(o -> o.type().equals(type)).mapToInt(ObjectIdentifier::instance).max().orElse(0);
        while (n > 0 && (n >= ObjectIdentifier.MAX_INSTANCE - 1 || before.contains(ObjectIdentifier.of(type, n)))) {
            n = n >= ObjectIdentifier.MAX_INSTANCE - 1 ? 1 : n + 1;
        }
        return ObjectIdentifier.of(type, n == 0 ? 1 : n);
    }

    private List<PropertyValue> initial(ObjectType type) {
        return List.of(PropertyValue.of(NAME, BACnetValue.CharacterString.of(name)),
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        type.equals(ObjectType.ANALOG_VALUE) ? new BACnetValue.Real(1f) : new BACnetValue.Enumerated(1)));
    }

    // ---- the checks ----------------------------------------------------------------------------------------------

    void run(List<Check> checks) throws InterruptedException {
        objects(checks);
        lists(checks);
        week(checks);
    }

    private void objects(List<Check> checks) throws InterruptedException {
        String byType = "CreateObject with a type makes a new object, and the answer names it";
        String byId = "CreateObject with an identifier makes this object";
        String withValues = "CreateObject applies the initial values";
        String deletes = "an object that DeleteObject removed is unknown";
        if (!p.executes("create-object") || !p.executes("delete-object")) {
            String why = "the device does not announce CreateObject and DeleteObject";
            checks.add(p.notApplicable("create-by-type", byType, why));
            checks.add(p.notApplicable("create-by-identifier", byId, why));
            checks.add(p.notApplicable("create-with-values", withValues, why));
            checks.add(p.notApplicable("delete-object", deletes, why));
            return;
        }
        List<Deletion> deletions = new ArrayList<>();
        String none = "the device creates no analog value and no binary value";
        Tally c = new Tally(p, writer, "create-by-type", byType);
        ObjectType type = TYPES.get(0);
        Optional<ObjectIdentifier> free = Optional.empty();
        for (ObjectType t : TYPES) {
            Creation made = make(c, t, Optional.empty(), List.of(), deletions);
            if (made.made().isPresent()) {
                type = t;
                free = made.made().filter(o -> !before.contains(o));
                break;
            }
            if (made.failure().filter(ProbeObjectChecks::unsupported).isEmpty()) {
                break;
            }
        }
        checks.add(c.end(none));

        // The identifier that the device chose is free again, and the device permits it.
        ObjectIdentifier id = free.orElse(free(type));
        c = new Tally(p, writer, "create-by-identifier", byId);
        make(c, type, Optional.of(id), List.of(), deletions);
        checks.add(c.end(none));

        c = new Tally(p, writer, "create-with-values", withValues);
        Undo[] undo = new Undo[1];
        Optional<ObjectIdentifier> made = create(c, type, Optional.empty(), initial(type), undo).made();
        if (made.isPresent() && !before.contains(made.get())) {
            try {
                BACnetValue v = writer.read(made.get(), NAME);
                if (!v.equals(BACnetValue.CharacterString.of(name)) && !Values.plain(v).equals(name)) {
                    c.fail(where(made.get(), NAME.property()), "the new object does not have the name that it got", ok(v));
                }
            } catch (BACnetException e) {
                c.fail(where(made.get(), NAME.property()), "the new object cannot be read", outcome(e));
            }
            delete(made.get(), undo[0], deletions);
        }
        checks.add(c.end(none));

        c = new Tally(p, writer, "delete-object", deletes);
        int sent = 0;
        for (Deletion d : deletions) {
            sent += d.requests();
            c.tested(new BACnetValue.ObjectId(d.object()));
            if (!d.problem().isEmpty()) {
                c.fail(Values.object(d.object()), d.problem(), d.actual());
            }
        }
        checks.add(c.end("the run created no object", sent));
        writer.undo(unnamed);
    }

    /** What happened to an object that the run created, when the run deleted it. */
    private record Deletion(ObjectIdentifier object, int requests, String problem, Map<String, Object> actual) {
    }

    /** Whether the device says that it cannot create an object of this type. */
    private static boolean unsupported(BACnetException e) {
        return DeviceProbe.error(e, ErrorCode.UNSUPPORTED_OBJECT_TYPE, ErrorCode.DYNAMIC_CREATION_NOT_SUPPORTED);
    }

    /** Whether the device answered that it does not execute the request. */
    private static boolean refused(BACnetException e) {
        return e instanceof BACnetErrorException || e instanceof BACnetRejectException;
    }

    private Creation make(Tally c, ObjectType type, Optional<ObjectIdentifier> id, List<PropertyValue> values,
            List<Deletion> deletions) throws InterruptedException {
        Undo[] undo = new Undo[1];
        Creation made = create(c, type, id, values, undo);
        if (made.made().isPresent() && !before.contains(made.made().get())) {
            delete(made.made().get(), undo[0], deletions);
        }
        return made;
    }

    /** Creates an object, and reads it. {@code undo} gets what deletes it at the end of the run. */
    private Creation create(Tally c, ObjectType type, Optional<ObjectIdentifier> id, List<PropertyValue> values,
            Undo[] undo) throws InterruptedException {
        // Only an answer tells that the run made an object: without one, it can be the object of another client.
        AtomicReference<ObjectIdentifier> made = new AtomicReference<>();
        undo[0] = new Undo(id.orElse(p.deviceObject), "the new object of type " + type.name(),
                () -> made.get() == null ? Optional.empty() : remove(made.get()));
        writer.keep(unnamed);
        Optional<BACnetException> e = writer.act(create(type, id, values), Optional.of(undo[0]), () -> {
            made.set(p.session.await(id.isPresent() ? p.session.client().createObject(p.dev, id.get(), values)
                    : p.session.client().createObject(p.dev, type, values)));
            mine.add(made.get());
        });
        String at = id.map(Values::object).orElse(type.name());
        if (e.isPresent()) {
            boolean refused = refused(e.get());
            writer.forget(undo[0]);
            if (unsupported(e.get())) {
                c.skip(id.orElse(p.deviceObject), "the device does not create an object of type " + type.name());
            } else if (refused) {
                c.variant(at, "the device refuses the creation", outcome(e.get()));
            } else {
                c.fail(at, "the creation failed", outcome(e.get()));
            }
            return new Creation(Optional.empty(), e);
        }
        ObjectIdentifier o = made.get();
        c.tested(new BACnetValue.ObjectId(o));
        if (before.contains(o) || !o.type().equals(type)) {
            c.fail(at, "the answer names an object that is not a new one of this type",
                    ok(new BACnetValue.ObjectId(o)));
            return new Creation(Optional.of(o), Optional.empty());
        }
        try {
            BACnetValue v = writer.read(o, IDENTIFIER);
            if (!v.equals(new BACnetValue.ObjectId(o))) {
                c.fail(where(o, IDENTIFIER.property()), "the new object has another identifier", ok(v));
            }
        } catch (BACnetException x) {
            c.fail(where(o, IDENTIFIER.property()), "the new object cannot be read", outcome(x));
        }
        return new Creation(Optional.of(o), Optional.empty());
    }

    private void delete(ObjectIdentifier o, Undo undo, List<Deletion> deletions) throws InterruptedException {
        int start = writer.requests();
        Optional<BACnetException> e = writer.act(deletion(o), Optional.empty(), () -> deleteNow(o));
        String problem = e.isPresent() ? "the deletion failed" : "";
        Map<String, Object> actual = e.map(ProbeReport::outcome).orElse(Map.of("kind", "ok"));
        try {
            if (e.isEmpty() && exists(o)) {
                problem = "the device accepted the deletion, and the object is still there";
            }
        } catch (BACnetException x) {
            problem = "after the deletion, a read gives another error than unknown-object";
            actual = outcome(x);
        }
        deletions.add(new Deletion(o, writer.requests() - start, problem, actual));
        if (problem.isEmpty()) {
            writer.forget(undo); // gone: an object with this identifier is now a new one, which an answer must name
            mine.remove(o);
        } else {
            writer.undo(undo);
        }
    }

    private Action deletion(ObjectIdentifier o) {
        return writer.action("delete-object", Optional.of(o), Map.of(), "delete " + Values.object(o)
                + ", which this run created");
    }

    private void deleteNow(ObjectIdentifier o) throws BACnetException, InterruptedException {
        p.session.await(p.session.client().deleteObject(p.dev, o));
    }

    private boolean exists(ObjectIdentifier o) throws BACnetException, InterruptedException {
        try {
            writer.read(o, IDENTIFIER);
            return true;
        } catch (BACnetErrorException e) {
            // Each object has an Object_Identifier: without it, there is no object.
            if (DeviceProbe.error(e, ErrorCode.UNKNOWN_OBJECT, ErrorCode.UNKNOWN_PROPERTY)) {
                return false;
            }
            throw e;
        }
    }

    private Optional<String> remove(ObjectIdentifier o) throws BACnetException, InterruptedException {
        if (before.contains(o)) {
            return Optional.empty();
        }
        if (!exists(o)) {
            mine.remove(o);
            return Optional.empty();
        }
        Optional<String> failure = writer.back(deletion(o), () -> deleteNow(o));
        if (!exists(o)) {
            mine.remove(o);
            return Optional.empty();
        }
        return Optional.of(Values.object(o) + " is still there: " + failure.orElse("the device accepted its deletion"));
    }

    /** The new objects that no answer named: each one can be the one of this run, or of another client. */
    private Optional<String> unnamed() throws BACnetException, InterruptedException {
        writer.count(1);
        List<String> fresh = p.session.await(p.session.client().readObjectList(p.dev)).stream()
                .filter(o -> TYPES.contains(o.type()) && !before.contains(o) && !mine.contains(o)).limit(4)
                .map(Values::object).toList();
        return fresh.isEmpty() ? Optional.empty() : Optional.of("no answer named these new objects: "
                + String.join(", ", fresh) + ". They were left, because another client can have made them");
    }

    // ---- the destinations of a Notification Class -----------------------------------------------------------------

    private void lists(List<Check> checks) throws InterruptedException {
        String adds = "AddListElement adds a destination to Recipient_List, and keeps the others";
        String removes = "RemoveListElement removes this destination, and keeps the others";
        if (notifiers.isEmpty() || !p.executes("add-list-element") || !p.executes("remove-list-element")) {
            String why = notifiers.isEmpty() ? "no Notification Class is named"
                    : "the device does not announce AddListElement and RemoveListElement";
            checks.add(p.notApplicable("add-list-element", adds, why));
            checks.add(p.notApplicable("remove-list-element", removes, why));
            return;
        }
        Tally add = new Tally(p, writer, "add-list-element", adds);
        List<Notifier> added = new ArrayList<>();
        Map<Notifier, Undo> undos = new LinkedHashMap<>();
        for (Notifier n : notifiers) {
            Undo undo = new Undo(n.object(), "a destination in recipient-list", () -> takeOut(n));
            undos.put(n, undo);
            String at = where(n.object(), RECIPIENTS.property());
            Optional<BACnetException> e = writer.act(element(n, false, List.of(n.entry())), Optional.of(undo),
                    () -> p.session.await(p.session.client().addListElement(p.dev, n.object(), RECIPIENTS,
                            DESTINATIONS.encode(List.of(n.entry())))));
            add.ran();
            if (e.isPresent() && !refused(e.get())) {
                add.fail(at, "the request got no usable answer", outcome(e.get()));
                continue;
            }
            if (e.isPresent()) {
                add.variant(at, "the device does not take the new destination", outcome(e.get()));
                continue;
            }
            try {
                List<Destination> now = list(n);
                if (n.added(now).isEmpty()) {
                    add.fail(at, "accepted, and the list does not have the new destination", size(now));
                    continue;
                }
                added.add(n);
                if (!now.contains(n.entry())) {
                    add.variant(at, "the device changed a field of the new destination", size(now));
                }
                if (!n.othersKept(now)) {
                    add.fail(at, "another destination of the list changed", size(now));
                }
            } catch (BACnetException x) {
                add.fail(at, "the list cannot be read after the change", outcome(x));
            }
        }
        checks.add(add.end(""));
        Tally remove = new Tally(p, writer, "remove-list-element", removes);
        for (Notifier n : added) {
            String at = where(n.object(), RECIPIENTS.property());
            remove.ran();
            try {
                List<Destination> mine = n.added(list(n));
                Optional<BACnetException> e = writer.act(element(n, true, mine), Optional.empty(), () -> out(n, mine));
                List<Destination> now = list(n);
                if (e.isPresent()) {
                    remove.fail(at, "the removal failed", outcome(e.get()));
                } else if (!n.added(now).isEmpty()) {
                    remove.fail(at, "accepted, and the destination is still in the list", size(now));
                } else if (!n.othersKept(now)) {
                    remove.fail(at, "another destination of the list changed", size(now));
                }
            } catch (BACnetException x) {
                remove.fail(at, "the list cannot be read", outcome(x));
            }
        }
        for (Undo u : undos.values()) {
            writer.undo(u);
        }
        checks.add(remove.end("the device took no new destination"));
    }

    private static Map<String, Object> size(List<Destination> list) {
        return Map.of("kind", "ok", "type", "list", "value", list.size() + " destinations");
    }

    private List<Destination> list(Notifier n) throws BACnetException, InterruptedException {
        return DESTINATIONS.decode(writer.read(n.object(), RECIPIENTS));
    }

    private void out(Notifier n, List<Destination> elements) throws BACnetException, InterruptedException {
        p.session.await(p.session.client().removeListElement(p.dev, n.object(), RECIPIENTS,
                DESTINATIONS.encode(elements)));
    }

    /** Takes the destination of the run out of the list: with RemoveListElement, else with a write of the list. */
    private Optional<String> takeOut(Notifier n) throws BACnetException, InterruptedException {
        List<Destination> now = list(n);
        List<Destination> mine = n.added(now);
        if (!mine.isEmpty()) {
            writer.back(element(n, true, mine), () -> out(n, mine));
            now = list(n);
        }
        if (!n.added(now).isEmpty()) {
            List<Destination> others = new ArrayList<>(now);
            others.removeAll(n.added(now));
            Optional<String> failure = writer.back(writer.restoring(n.object(), RECIPIENTS,
                    DESTINATIONS.encode(now), DESTINATIONS.encode(others)));
            now = list(n);
            if (!n.added(now).isEmpty()) {
                return Optional.of("the destination " + Recipients.text(RECIPIENT) + " is still in the list: "
                        + failure.orElse("the device accepted its removal"));
            }
        }
        return n.othersKept(now) ? Optional.empty()
                : Optional.of("another destination of the list is not as before the run: it was left");
    }

    // ---- the schedule --------------------------------------------------------------------------------------------

    private void week(List<Check> checks) throws InterruptedException {
        week(checks, "schedule-week", "a write of the present Weekly_Schedule is accepted, and changes nothing", WEEK,
                "the device refuses its own week");
        week(checks, "schedule-day", "a write of one day of Weekly_Schedule is accepted, and changes nothing", DAY,
                "the device refuses one day: write the whole week");
    }

    private void week(List<Check> checks, String check, String expected, PropertyReference ref, String refusal)
            throws InterruptedException {
        Tally c = new Tally(p, writer, check, expected);
        for (Weekly w : schedules) {
            Undo undo = new Undo(w.object(), "weekly-schedule", () -> putBack(w));
            String at = where(w.object(), WEEK.property());
            try {
                if (!writer.read(w.object(), WEEK).equals(w.week())) {
                    c.skip(w.object(), "another client changed the week since the plan: the run does not write it");
                    continue;
                }
            } catch (BACnetException x) {
                c.fail(at, "the schedule cannot be read before the write", outcome(x));
                continue;
            }
            writer.keep(undo);
            Optional<BACnetException> e = writer.writeSame(w.object(), ref, ref.equals(DAY) ? w.monday() : w.week());
            c.ran();
            if (e.isPresent() && refused(e.get())) {
                c.variant(at, refusal, outcome(e.get()));
            } else if (e.isPresent()) {
                c.fail(at, "the write got no usable answer", outcome(e.get()));
            }
            try {
                BACnetValue now = writer.read(w.object(), WEEK);
                if (!now.equals(w.week())) {
                    c.fail(at, "the schedule is not the same after the write", ok(now));
                }
            } catch (BACnetException x) {
                c.fail(at, "the schedule cannot be read after the write", outcome(x));
            }
            writer.undo(undo);
        }
        checks.add(c.end("no Schedule is named"));
    }

    private Optional<String> putBack(Weekly w) throws BACnetException, InterruptedException {
        BACnetValue now = writer.read(w.object(), WEEK);
        if (now.equals(w.week())) {
            return Optional.empty();
        }
        Optional<String> failure = writer.back(writer.restoring(w.object(), WEEK, now, w.week()));
        return writer.read(w.object(), WEEK).equals(w.week()) ? Optional.empty()
                : Optional.of("the week is not as before the run: " + failure.orElse("the device accepted the restore, "
                        + "but did not apply it"));
    }
}
