package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.ok;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;
import static com.monindo.protocol.bacnet.cli.command.ProbeReport.where;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.command.ProbeWriter.Refused;
import com.monindo.protocol.bacnet.cli.command.ProbeWriter.State;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.type.GroupChannelValue;
import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The checks of {@code probe-write}. Each one writes, reads what changed, and takes the write back before the next one. A
 * test that expects a refusal writes the present value, because some devices accept what they must refuse. Not
 * thread-safe.
 */
final class ProbeWriteChecks {

    /** The slot of a write without a priority. */
    static final int NO_PRIORITY = 16;
    private static final int MAX_MULTIPLE = 2;
    private static final PropertyIdentifier PV = PropertyIdentifier.PRESENT_VALUE;
    private static final PropertyReference PRESENT_VALUE = PropertyReference.of(PV);
    private static final PropertyReference IDENTIFIER = PropertyReference.of(PropertyIdentifier.OBJECT_IDENTIFIER);

    /**
     * A Channel object of {@code --object}.
     *
     * @param object the object
     * @param number its Channel_Number
     * @param group a control group of the channel; 0 when it has none
     * @param members its members, which {@code --object} names too
     */
    record Channel(ObjectIdentifier object, long number, long group, List<WriteTarget> members) {
        Channel {
            members = List.copyOf(members);
        }
    }

    private final DeviceProbe p;
    private final ProbeWriter writer;
    private final List<WriteTarget> targets;
    private final List<WriteTarget> inputs;
    private final List<Channel> channels;
    private final Optional<Priority> priority;
    /** Why an object gets no more writes. */
    private final Map<ObjectIdentifier, String> closed = new HashMap<>();
    /** The objects whose Object_Identifier refuses a write. */
    private final Set<ObjectIdentifier> refuses = new HashSet<>();
    /** The objects whose Present_Value refuses another datatype. */
    private final Set<ObjectIdentifier> strict = new HashSet<>();

    ProbeWriteChecks(DeviceProbe p, ProbeWriter writer, List<WriteTarget> targets, List<WriteTarget> inputs,
            List<Channel> channels, Optional<Priority> priority) {
        this.p = p;
        this.writer = writer;
        this.targets = List.copyOf(targets);
        this.inputs = List.copyOf(inputs);
        this.channels = List.copyOf(channels);
        this.priority = priority;
    }

    // ---- the plan ------------------------------------------------------------------------------------------------

    /** Each request that the checks can send, with the ones that take a write back. */
    List<Request> plan() {
        List<Request> out = new ArrayList<>();
        for (WriteTarget t : targets) {
            int slot = slot(t);
            t.test().ifPresent(v -> {
                add(out, t, v, sent(t), slot);
                if (t.commandable() && free(t)) {
                    add(out, t, v, Optional.empty(), NO_PRIORITY);
                } else if (!t.commandable()) {
                    add(out, t, v, Optional.of(Priority.of(NO_PRIORITY)), 0);
                }
            });
            WriteTarget.otherDatatype(t.present()).ifPresent(v -> add(out, t, v, sent(t), slot));
        }
        for (Change c : refusals()) {
            out.add(c);
        }
        multiple().filter(m -> p.executes("write-property-multiple")).ifPresent(m -> {
            out.add(multipleAction(m, Optional.empty()));
            m.forEach(t -> out.add(writer.back(t, slot(t), t.test().orElseThrow())));
            out.add(multipleAction(m.subList(0, 1), Optional.of(identifier(m.get(0)))));
            out.add(writer.back(m.get(0), slot(m.get(0)), m.get(0).test().orElseThrow()));
        });
        for (Channel c : channels) {
            if (reason(c).isEmpty()) {
                for (WriteGroupLayout l : WriteGroupLayout.values()) {
                    out.add(groupAction(c, l));
                }
                c.members().forEach(t -> out.add(writer.back(t, slot(t), t.test().orElseThrow())));
            }
        }
        return out;
    }

    private void add(List<Request> out, WriteTarget t, BACnetValue v, Optional<Priority> sent, int slot) {
        out.add(writer.change(t, v, sent));
        out.add(writer.back(t, slot, v));
    }

    private List<Change> refusals() {
        List<Change> out = new ArrayList<>();
        for (WriteTarget t : targets) {
            out.add(writer.same(t.object(), PropertyIdentifier.OBJECT_IDENTIFIER, new BACnetValue.ObjectId(t.object())));
        }
        for (WriteTarget t : inputs) {
            out.add(writer.same(t.object(), PV, t.present()));
        }
        return out;
    }

    /** The slot that the run uses for an object: 0 for an object without slots. */
    private int slot(WriteTarget t) {
        return t.commandable() ? priority.orElseThrow().level() : 0;
    }

    private Optional<Priority> sent(WriteTarget t) {
        return t.commandable() ? priority : Optional.empty();
    }

    /** Whether the slot of a write without a priority is empty. */
    private static boolean free(WriteTarget t) {
        return t.slots().get(NO_PRIORITY - 1) instanceof BACnetValue.Null;
    }

    private boolean usable(WriteTarget t) {
        return t.test().isPresent() && !closed.containsKey(t.object());
    }

    private Optional<List<WriteTarget>> multiple() {
        List<WriteTarget> m = targets.stream().filter(this::usable).limit(MAX_MULTIPLE).toList();
        return m.isEmpty() ? Optional.empty() : Optional.of(m);
    }

    // ---- the run -------------------------------------------------------------------------------------------------

    /** Runs the checks in order; each ended check goes to the list, also when the run stops before the next one. */
    void run(List<Check> checks) throws InterruptedException {
        withPriority(checks);
        checks.add(noPriority());
        plain(checks);
        checks.add(wrongDatatype());
        checks.add(readOnly());
        checks.add(writeMultiple());
        checks.add(multipleError());
        checks.add(group());
    }

    private void withPriority(List<Check> checks) throws InterruptedException {
        Tally write = new Tally(p, writer, "write-priority", "a write with a priority fills its slot of Priority_Array, and "
                + "Present_Value follows the first slot in use");
        Tally back = new Tally(p, writer, "relinquish", "a relinquish empties the slot, and Present_Value follows the next slot in use "
                + "or Relinquish_Default");
        int first = writer.requests();
        int relinquish = 0;
        for (WriteTarget t : targets) {
            if (!t.commandable() || blocked(write, t, slot(t))) {
                continue;
            }
            Optional<BACnetException> e = writer.write(t, t.test().orElseThrow(), priority, slot(t));
            write.tested(t.test().orElseThrow());
            if (e.isPresent()) {
                write.fail(where(t.object(), PV), "the write failed", outcome(e.get()));
                closed.put(t.object(), "the write with a priority failed");
            } else {
                effect(write, t, slot(t));
            }
            int before = writer.requests();
            if (restored(back, t, slot(t)) && e.isEmpty()) {
                back.tested(BACnetValue.Null.INSTANCE);
                followsAgain(back, t);
            }
            relinquish += writer.requests() - before;
        }
        int all = writer.requests() - first;
        String none = "no commandable object is named";
        checks.add(write.end(none, all - relinquish));
        checks.add(back.end(none, relinquish));
    }

    private Check noPriority() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-no-priority", "a write without a priority goes to slot 16 of a commandable object");
        for (WriteTarget t : targets) {
            if (!t.commandable() || skipped(c, t)) {
                continue;
            }
            if (!free(t)) {
                c.skip(t.object(), "slot 16 is in use");
                continue;
            }
            if (changed(c, t, NO_PRIORITY)) {
                continue;
            }
            Optional<BACnetException> e = writer.write(t, t.test().orElseThrow(), Optional.empty(), NO_PRIORITY);
            c.tested(t.test().orElseThrow());
            if (e.isPresent()) {
                c.fail(where(t.object(), PV), "the write without a priority failed", outcome(e.get()));
            } else {
                effect(c, t, NO_PRIORITY);
            }
            restored(c, t, NO_PRIORITY);
        }
        return c.end("no commandable object is named");
    }

    /** The writes to objects without a Priority_Array: without a priority, then with one. */
    private void plain(List<Check> checks) throws InterruptedException {
        String none = "each object that is named is commandable";
        Tally c = new Tally(p, writer, "write-value", "a write to a value that is not commandable changes Present_Value");
        for (WriteTarget t : targets) {
            if (t.commandable() || blocked(c, t, 0)) {
                continue;
            }
            Optional<BACnetException> e = writer.write(t, t.test().orElseThrow(), Optional.empty(), 0);
            if (e.isPresent() && DeviceProbe.error(e.get(), ErrorCode.WRITE_ACCESS_DENIED)) {
                c.skip(t.object(), "Present_Value is read-only");
                closed.put(t.object(), "Present_Value is read-only");
            } else {
                c.tested(t.test().orElseThrow());
                if (e.isPresent()) {
                    c.fail(where(t.object(), PV), "the write failed", outcome(e.get()));
                    closed.put(t.object(), "the write failed");
                } else {
                    effect(c, t, 0);
                }
            }
            restored(c, t, 0);
        }
        checks.add(c.end(none));
        Tally w = new Tally(p, writer, "write-value-priority", "a value that is not commandable ignores the priority of a write");
        for (WriteTarget t : targets) {
            if (t.commandable() || blocked(w, t, 0)) {
                continue;
            }
            Optional<BACnetException> e = writer.write(t, t.test().orElseThrow(),
                    Optional.of(Priority.of(NO_PRIORITY)), 0);
            w.tested(t.test().orElseThrow());
            if (e.isPresent()) {
                w.variant(where(t.object(), PV), "the device refuses a priority here", outcome(e.get()));
            } else {
                effect(w, t, 0);
            }
            restored(w, t, 0);
        }
        checks.add(w.end(none));
    }

    private Check wrongDatatype() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-wrong-datatype", "the present value in another datatype gives property/"
                + "invalid-data-type");
        for (WriteTarget t : targets) {
            if (closed.containsKey(t.object())) {
                c.skip(t.object(), closed.get(t.object()));
                continue;
            }
            Optional<BACnetValue> other = WriteTarget.otherDatatype(t.present());
            if (other.isEmpty()) {
                c.skip(t.object(), "the value has no form in another datatype");
                continue;
            }
            if (changed(c, t, slot(t))) {
                continue;
            }
            c.tested(other.get());
            Optional<BACnetException> e = writer.write(t, other.get(), sent(t), slot(t));
            if (e.isEmpty()) {
                Optional<State> s = settled(c, t, x -> true);
                if (s.isPresent()) {
                    BACnetValue now = t.commandable() ? s.get().slots().get(slot(t) - 1) : s.get().present();
                    if (now.getClass().equals(t.present().getClass()) && WriteTarget.holds(now, t.present())) {
                        c.variant(where(t.object(), PV), "the device converts another datatype", ok(now));
                    } else {
                        c.fail(where(t.object(), PV), "accepted, and the property does not hold the value in its "
                                + "datatype", ok(now));
                    }
                }
            } else {
                if (e.get() instanceof BACnetErrorException) {
                    strict.add(t.object());
                }
                if (!datatypeRefused(e.get())) {
                    c.variant(where(t.object(), PV), "refused, with another error", outcome(e.get()));
                }
            }
            restored(c, t, slot(t));
        }
        return c.end("no object can be written");
    }

    private static boolean datatypeRefused(BACnetException e) {
        return DeviceProbe.error(e, ErrorCode.INVALID_DATA_TYPE) || e instanceof BACnetRejectException r
                && List.of(RejectReason.INVALID_PARAMETER_DATA_TYPE, RejectReason.INVALID_TAG).contains(r.reason());
    }

    private Check readOnly() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-read-only", "a write of the present value to a read-only property gives property/"
                + "write-access-denied");
        for (Change r : refusals()) {
            PropertyIdentifier prop = r.property().property();
            BACnetValue value = r.value();
            if (prop.equals(PV)) {
                try {
                    value = writer.read(r.object(), PRESENT_VALUE); // an input moves: the value of now, not of the plan
                } catch (BACnetException x) {
                    c.fail(where(r.object(), prop), "cannot be read before the write", outcome(x));
                    continue;
                }
            }
            Optional<BACnetException> e = writer.writeSame(r.object(), prop, value);
            c.tested(value);
            if (e.isEmpty()) {
                c.variant(where(r.object(), prop), "the device accepts the write", Map.of("kind", "ok"));
            } else {
                if (e.get() instanceof BACnetErrorException && prop.equals(PropertyIdentifier.OBJECT_IDENTIFIER)) {
                    refuses.add(r.object());
                }
                if (!DeviceProbe.error(e.get(), ErrorCode.WRITE_ACCESS_DENIED)) {
                    c.variant(where(r.object(), prop), "refused, with another error", outcome(e.get()));
                }
            }
        }
        return c.end("no object to check");
    }

    // ---- WritePropertyMultiple -----------------------------------------------------------------------------------

    /** The second write of the check of an error: the device refused it alone, and it holds the present value. */
    private record Second(ObjectIdentifier object, PropertyValue write, Optional<Refused> datatype) {
    }

    private static Second identifier(WriteTarget t) {
        return new Second(t.object(), PropertyValue.of(IDENTIFIER, new BACnetValue.ObjectId(t.object())),
                Optional.empty());
    }

    /** Object_Identifier of the same object, else the Present_Value of another object in another datatype. */
    private Optional<Second> second(WriteTarget first) {
        if (refuses.contains(first.object())) {
            return Optional.of(identifier(first));
        }
        return targets.stream().filter(t -> !t.object().equals(first.object()) && !closed.containsKey(t.object())
                && strict.contains(t.object())).findFirst().map(t -> {
                    BACnetValue v = WriteTarget.otherDatatype(t.present()).orElseThrow();
                    return new Second(t.object(), new PropertyValue(PRESENT_VALUE, v, sent(t).orElse(null)),
                            Optional.of(new Refused(t, slot(t), v)));
                });
    }

    private Action multipleAction(List<WriteTarget> m, Optional<Second> error) {
        List<Object> writes = new ArrayList<>();
        for (WriteTarget t : m) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("object", Values.object(t.object()));
            x.put("property", PV.name());
            x.put("priority", t.commandable() ? slot(t) : null);
            x.put("before", Values.json(t.present()));
            x.put("value", Values.json(t.test().orElseThrow()));
            writes.add(x);
        }
        error.ifPresent(e -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("object", Values.object(e.object()));
            x.put("property", e.write().reference().property().name());
            x.put("priority", e.write().optionalPriority().map(Priority::level).orElse(null));
            x.put("value", Values.json(e.write().value()));
            writes.add(x);
        });
        return writer.action("write-property-multiple", Optional.empty(), Map.of("writes", writes),
                "write " + String.join(", ", m.stream().map(t -> Values.plain(t.test().orElseThrow()) + " to "
                        + Values.object(t.object())).toList()) + error.map(e -> ", then the present "
                        + e.write().reference().property().name() + " of " + Values.object(e.object()) + (e.datatype()
                        .isPresent() ? " in another datatype," : ",")).orElse("")
                        + " with WritePropertyMultiple");
    }

    private Optional<BACnetException> sendMultiple(List<WriteTarget> m, Optional<Second> error) throws InterruptedException {
        List<WriteAccessSpecification> specs = new ArrayList<>();
        Map<WriteTarget, Integer> changed = new LinkedHashMap<>();
        for (WriteTarget t : m) {
            changed.put(t, slot(t));
            List<PropertyValue> values = new ArrayList<>();
            values.add(new PropertyValue(PRESENT_VALUE, t.test().orElseThrow(), sent(t).orElse(null)));
            error.filter(e -> e.object().equals(t.object())).ifPresent(e -> values.add(e.write()));
            specs.add(new WriteAccessSpecification(t.object(), values));
        }
        error.filter(e -> e.datatype().isPresent()).ifPresent(e -> specs.add(new WriteAccessSpecification(e.object(),
                List.of(e.write()))));
        return writer.send(multipleAction(m, error), changed, error.flatMap(Second::datatype), true,
                () -> p.session.await(p.session.client().writePropertyMultiple(p.dev, specs)));
    }

    private Check writeMultiple() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-multiple", "WritePropertyMultiple applies each write of the request");
        if (multiple().isEmpty() || !p.executes("write-property-multiple")) {
            return c.end(multiple().isEmpty() ? "no object can be written"
                    : "Protocol_Services_Supported has no WritePropertyMultiple");
        }
        List<WriteTarget> m = new ArrayList<>();
        for (WriteTarget t : multiple().orElseThrow()) {
            if (!changed(c, t, slot(t))) {
                m.add(t);
            }
        }
        if (m.isEmpty()) {
            return c.end("");
        }
        Optional<BACnetException> e = sendMultiple(m, Optional.empty());
        for (WriteTarget t : m) {
            c.tested(t.test().orElseThrow());
            if (e.isEmpty()) {
                effect(c, t, slot(t));
            }
        }
        e.ifPresent(x -> c.fail("write-property-multiple", "the request failed", outcome(x)));
        for (WriteTarget t : m) {
            restored(c, t, slot(t));
        }
        return c.end("");
    }

    private Check multipleError() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-multiple-error", "an error in the second write names it, and the first write stays in "
                + "effect");
        Optional<WriteTarget> first = targets.stream().filter(this::usable).filter(t -> second(t).isPresent())
                .findFirst();
        if (first.isEmpty() || !p.executes("write-property-multiple")) {
            return c.end(first.isEmpty() ? "no write of a present value is refused, so that nothing can cause the error"
                    : "Protocol_Services_Supported has no WritePropertyMultiple");
        }
        WriteTarget t = first.get();
        Second wrong = second(t).orElseThrow();
        if (changed(c, t, slot(t)) || wrong.datatype().isPresent() && changed(c, wrong.datatype().get().target(),
                wrong.datatype().get().slot())) {
            return c.end("");
        }
        c.tested(t.test().orElseThrow());
        Optional<BACnetException> e = sendMultiple(List.of(t), Optional.of(wrong));
        PropertyIdentifier prop = wrong.write().reference().property();
        String at = where(wrong.object(), prop);
        if (e.isEmpty()) {
            c.variant(at, "the device accepts the request, but refused this write alone", Map.of("kind", "ok"));
        } else if (e.get() instanceof BACnetErrorException x) {
            if (x.firstFailedWrite().filter(f -> f.object().equals(wrong.object()) && f.property().property()
                    .equals(prop)).isEmpty()) {
                c.fail(at, "the error does not name this write as the first that failed", outcome(x));
            }
        } else if (!(e.get() instanceof BACnetRejectException)) {
            c.fail(at, "the request failed without the error of this write", outcome(e.get()));
        }
        boolean rejected = e.filter(BACnetRejectException.class::isInstance).isPresent();
        Optional<State> s = settled(c, t, x -> holds(t, x, slot(t)) != rejected);
        if (s.isPresent()) {
            boolean kept = holds(t, s.get(), slot(t));
            c.facts.put("firstInEffect", kept);
            if (rejected && kept) {
                c.fail(at, "the device rejects the request, but executed the first write", outcome(e.get()));
            } else if (rejected) {
                c.variant(at, "the device rejects the whole request and executes no write", outcome(e.get()));
            } else if (!kept) {
                c.variant(where(t.object(), PV), "the first write is not in effect", ok(s.get().present()));
            }
        }
        restored(c, t, slot(t));
        if (wrong.datatype().isPresent()) {
            restored(c, wrong.datatype().get().target(), wrong.datatype().get().slot());
        }
        return c.end("");
    }

    // ---- WriteGroup ----------------------------------------------------------------------------------------------

    /** Why a channel cannot be checked, or empty. */
    private Optional<String> reason(Channel c) {
        if (c.group() == 0) {
            return Optional.of("the channel has no control group");
        }
        if (c.members().isEmpty()) {
            return Optional.of("the channel has no member");
        }
        for (WriteTarget t : c.members()) {
            if (!usable(t)) {
                return Optional.of(Values.object(t.object()) + ": " + (t.test().isEmpty() ? t.why()
                        : closed.get(t.object())));
            }
            if (!t.test().equals(c.members().get(0).test())) {
                return Optional.of("the members do not have the same present value and datatype, and one write gives "
                        + "all of them one value");
            }
        }
        return Optional.empty();
    }

    private Action groupAction(Channel c, WriteGroupLayout layout) {
        BACnetValue v = c.members().get(0).test().orElseThrow();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("group", c.group());
        fields.put("priority", groupPriority());
        fields.put("layout", layoutName(layout));
        fields.put("channels", List.of(Map.of("channel", c.number(), "value", Values.json(v))));
        return writer.action("write-group", Optional.of(c.object()), fields, "write " + Values.plain(v) + " to channel "
                + c.number() + " of group " + c.group() + " at priority " + groupPriority() + ", layout "
                + layoutName(layout));
    }

    private int groupPriority() {
        return priority.map(Priority::level).orElse(NO_PRIORITY);
    }

    private static String layoutName(WriteGroupLayout l) {
        return Ascii.lower(l.name()).replace('_', '-');
    }

    private Check group() throws InterruptedException {
        Tally c = new Tally(p, writer, "write-group", "a WriteGroup with the standard layout changes each member of the channel");
        for (Channel ch : channels) {
            Optional<String> no = reason(ch);
            if (no.isPresent()) {
                c.skip(ch.object(), no.get());
                continue;
            }
            Optional<WriteGroupLayout> works = Optional.empty();
            boolean moved = false;
            boolean sent = false;
            for (WriteGroupLayout l : WriteGroupLayout.values()) {
                for (WriteTarget t : ch.members()) {
                    moved |= changed(c, t, slot(t));
                }
                if (moved) {
                    break;
                }
                if (!sent) {
                    c.tested(ch.members().get(0).test().orElseThrow());
                    sent = true;
                }
                if (layout(c, ch, l)) {
                    works = Optional.of(l);
                    break;
                }
            }
            if (moved && works.isEmpty()) {
                if (sent) {
                    c.variant(Values.object(ch.object()), "a layout had no effect, then another client changed a member: "
                            + "the other layouts were not sent", Map.of("kind", "ok"));
                }
                continue;
            }
            c.facts.put("layout", works.map(ProbeWriteChecks::layoutName).orElse("none"));
            if (works.isEmpty()) {
                c.fail(Values.object(ch.object()), "no layout changes the members", Map.of("kind", "ok"));
            } else if (works.get() != WriteGroupLayout.STANDARD) {
                c.variant(Values.object(ch.object()), "only the layout " + layoutName(works.get()) + " works",
                        Map.of("kind", "ok"));
            }
        }
        return c.end("no Channel object is named");
    }

    /** Sends one layout, and reads the members: the service has no answer. */
    private boolean layout(Tally c, Channel ch, WriteGroupLayout l) throws InterruptedException {
        Map<WriteTarget, Integer> changed = new LinkedHashMap<>();
        ch.members().forEach(t -> changed.put(t, slot(t)));
        WriteGroupRequest request = new WriteGroupRequest(ch.group(), groupPriority(), List.of(new GroupChannelValue(
                ch.number(), WriteGroupCommand.value(ch.members().get(0).test().orElseThrow()), Optional.empty())),
                Optional.of(true));
        Optional<BACnetException> e = writer.send(groupAction(ch, l), changed, Optional.empty(), false,
                () -> p.session.await(p.session.client().writeGroup(p.dev, request, l)));
        boolean all = e.isEmpty();
        e.ifPresent(x -> c.fail(Values.object(ch.object()), "the request was not sent", outcome(x)));
        for (WriteTarget t : ch.members()) {
            if (all) {
                Optional<State> s = settled(c, t, x -> holds(t, x, slot(t)));
                all = s.isPresent() && holds(t, s.get(), slot(t));
            }
        }
        for (WriteTarget t : ch.members()) {
            all &= restored(c, t, slot(t));
        }
        return all;
    }

    // ---- what a write did ----------------------------------------------------------------------------------------

    /** Whether the check leaves an object out: it has no test value, or a check before closed it. */
    private boolean skipped(Tally c, WriteTarget t) {
        if (!usable(t)) {
            c.skip(t.object(), t.test().isEmpty() ? t.why() : closed.get(t.object()));
            return true;
        }
        return false;
    }

    /** Whether the check leaves a place out: a check before closed the object, or another client changed the place. */
    private boolean blocked(Tally c, WriteTarget t, int slot) throws InterruptedException {
        return skipped(c, t) || changed(c, t, slot);
    }

    /** Reads a place just before a write. An object that another client changes gets no more writes. */
    private boolean changed(Tally c, WriteTarget t, int slot) throws InterruptedException {
        try {
            Optional<String> why = writer.changed(t, slot);
            why.ifPresent(w -> {
                c.skip(t.object(), w);
                closed.put(t.object(), w);
            });
            return why.isPresent();
        } catch (BACnetException e) {
            c.fail(where(t.object(), PV), "cannot be read before the write", outcome(e));
            closed.put(t.object(), "it cannot be read before a write");
            return true;
        }
    }

    private static boolean holds(WriteTarget t, State s, int slot) {
        BACnetValue now = slot == 0 ? s.present() : s.slots().size() >= slot ? s.slots().get(slot - 1)
                : BACnetValue.Null.INSTANCE;
        return WriteTarget.holds(now, t.test().orElseThrow());
    }

    private static boolean follows(WriteTarget t, State s) {
        return !t.commandable() || t.controlling(s.slots()).map(v -> WriteTarget.holds(s.present(), v)).orElse(true);
    }

    private Optional<State> settled(Tally c, WriteTarget t, Predicate<State> expected)
            throws InterruptedException {
        try {
            return Optional.of(writer.settle(t, expected));
        } catch (BACnetException e) {
            c.fail(where(t.object(), PV), "cannot be read after the write", outcome(e));
            return Optional.empty();
        }
    }

    /** Reads an object after a write that the device accepted, and compares. */
    private void effect(Tally c, WriteTarget t, int slot) throws InterruptedException {
        Optional<State> read = settled(c, t, x -> holds(t, x, slot) && follows(t, x));
        if (read.isEmpty()) {
            return;
        }
        State s = read.get();
        if (!holds(t, s, slot)) {
            String at = where(t.object(), slot == 0 ? PV : PropertyIdentifier.PRIORITY_ARRAY);
            c.fail(at, slot == 0 ? "the write was accepted, but the value is another one" : "the write was accepted, but "
                    + "slot " + slot + " does not hold the value", ok(slot == 0 || s.slots().size() < slot ? s.present()
                    : s.slots().get(slot - 1)));
            return;
        }
        if (!follows(t, s)) {
            c.fail(where(t.object(), PV), "does not follow the first slot in use", ok(s.present()));
        }
        BACnetValue now = slot == 0 ? s.present() : s.slots().get(slot - 1);
        if (!WriteTarget.same(now, t.test().orElseThrow())) {
            c.variant(where(t.object(), PV), "the device rounds the value", ok(now));
        }
    }

    /** After a relinquish: Present_Value follows what is left in the slots. */
    private void followsAgain(Tally c, WriteTarget t) throws InterruptedException {
        settled(c, t, x -> follows(t, x)).filter(s -> !follows(t, s)).ifPresent(s -> c.fail(where(t.object(), PV),
                "does not follow the next slot in use or Relinquish_Default", ok(s.present())));
        OptionalInt first = OptionalInt.empty();
        for (int i = 0; i < t.slots().size() && first.isEmpty(); i++) {
            first = t.slots().get(i) instanceof BACnetValue.Null ? first : OptionalInt.of(i + 1);
        }
        c.facts.put(first.isEmpty() ? "toRelinquishDefault" : "toSlot", first.isEmpty() ? true : first.getAsInt());
    }

    /** Takes a write back. When this fails, the object gets no more writes. */
    private boolean restored(Tally c, WriteTarget t, int slot) throws InterruptedException {
        Optional<String> left = writer.restore(t, slot);
        left.ifPresent(why -> {
            c.fail(where(t.object(), PV), "not restored: " + why, Map.of("kind", "ok"));
            closed.put(t.object(), "a write was not restored");
        });
        return left.isEmpty();
    }
}
