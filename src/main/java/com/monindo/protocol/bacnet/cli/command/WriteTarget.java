package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.command.CheckoutCommand.OptionalDoubleValue;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.util.List;
import java.util.Optional;

/**
 * One object that {@code probe-write} writes: its state before the run, and the value to write. Immutable.
 *
 * @param object the object
 * @param name its name, printable and cut; empty when it was not read
 * @param present the Present_Value before the run
 * @param slots the 16 slots of the Priority_Array before the run; empty when the object is not commandable
 * @param fallback the Relinquish_Default, if it was read
 * @param test the value to write, which differs from the present one; empty when there is none
 * @param why why there is no value to write, or that the object is an input; empty if none
 */
record WriteTarget(ObjectIdentifier object, String name, BACnetValue present, List<BACnetValue> slots,
        Optional<BACnetValue> fallback, Optional<BACnetValue> test, String why) {

    /** The longest text that gets one more character. */
    private static final int MAX_TEXT = 100;
    /** How much a device can round a value that the run wrote: the run changes a number by 1. */
    private static final double ROUNDING = 0.5;

    WriteTarget {
        slots = List.copyOf(slots);
    }

    boolean commandable() {
        return !slots.isEmpty();
    }

    /** The value that the slots give: the first slot in use, else the Relinquish_Default. */
    Optional<BACnetValue> controlling(List<BACnetValue> now) {
        return now.stream().filter(v -> !(v instanceof BACnetValue.Null)).findFirst().or(() -> fallback);
    }

    /**
     * Chooses a value that differs from the present one and that the device permits.
     *
     * @param type the type of the object
     * @param v the present value
     * @param min the Min_Pres_Value, if the device has it
     * @param max the Max_Pres_Value, if the device has it
     * @param states the Number_Of_States, if the device has it
     * @return the value, or empty when there is none
     */
    static Optional<BACnetValue> choose(ObjectType type, BACnetValue v, Optional<BACnetValue> min,
            Optional<BACnetValue> max, Optional<BACnetValue> states) {
        double low = limit(min, Double.NEGATIVE_INFINITY);
        double high = limit(max, Double.POSITIVE_INFINITY);
        return switch (v) {
            case BACnetValue.Real r -> step(r.value(), (float) (r.value() + 1.0), (float) (r.value() - 1.0), low, high)
                    .map(d -> new BACnetValue.Real(d.floatValue()));
            case BACnetValue.DoubleValue d -> step(d.value(), d.value() + 1, d.value() - 1, low, high)
                    .map(BACnetValue.DoubleValue::new);
            case BACnetValue.Enumerated e when Values.binary(type) && (e.value() == 0 || e.value() == 1) ->
                    Optional.of(new BACnetValue.Enumerated(1 - e.value()));
            case BACnetValue.Unsigned u when Values.multiState(type) -> {
                double n = limit(states, 0);
                yield n < 2 || u.value() < 1 ? Optional.empty()
                        : Optional.of(new BACnetValue.Unsigned(u.value() >= n ? 1 : u.value() + 1));
            }
            case BACnetValue.Unsigned u -> step(u.value(), u.value() + 1.0, u.value() - 1.0, Math.max(0, low),
                    Math.min(0xFFFF_FFFFL, high)).map(d -> new BACnetValue.Unsigned(d.longValue()));
            case BACnetValue.Signed s -> step(s.value(), s.value() + 1.0, s.value() - 1.0,
                    Math.max(Integer.MIN_VALUE, low), Math.min(Integer.MAX_VALUE, high))
                    .map(d -> new BACnetValue.Signed(d.longValue()));
            case BACnetValue.CharacterString c when c.text().length() <= MAX_TEXT ->
                    Optional.of(BACnetValue.CharacterString.of(c.text() + "*"));
            default -> Optional.empty();
        };
    }

    private static double limit(Optional<BACnetValue> v, double none) {
        return v.map(OptionalDoubleValue::of).filter(d -> !d.empty() && !Double.isNaN(d.value()))
                .map(OptionalDoubleValue::value).orElse(none);
    }

    /** The higher value, else the lower one: only a step of 1 that the datatype can hold, inside the limits. */
    private static Optional<Double> step(double v, double up, double down, double low, double high) {
        if (!Double.isFinite(v)) {
            return Optional.empty();
        }
        if (Math.abs(up - v - 1) < 0.01 && up >= low && up <= high) {
            return Optional.of(up);
        }
        return Math.abs(v - down - 1) < 0.01 && down >= low && down <= high ? Optional.of(down) : Optional.empty();
    }

    /** The present value in a datatype that the property does not have; empty when there is no such form. */
    static Optional<BACnetValue> otherDatatype(BACnetValue v) {
        return switch (v) {
            case BACnetValue.Real r -> Optional.of(new BACnetValue.DoubleValue(r.value()));
            case BACnetValue.DoubleValue d when Double.compare((float) d.value(), d.value()) == 0 ->
                    Optional.of(new BACnetValue.Real((float) d.value()));
            case BACnetValue.Enumerated e -> Optional.of(new BACnetValue.Unsigned(e.value()));
            case BACnetValue.Unsigned u -> Optional.of(new BACnetValue.Enumerated(u.value()));
            case BACnetValue.Signed s when s.value() >= 0 -> Optional.of(new BACnetValue.Unsigned(s.value()));
            default -> Optional.empty();
        };
    }

    /** Whether two values are the same value of the same datatype. */
    static boolean same(BACnetValue a, BACnetValue b) {
        return a.equals(b) || a instanceof BACnetValue.CharacterString x && b instanceof BACnetValue.CharacterString y
                && x.text().equals(y.text());
    }

    /** Whether two values are the same, or the same number in another datatype. */
    static boolean equal(BACnetValue a, BACnetValue b) {
        OptionalDoubleValue x = OptionalDoubleValue.of(a);
        OptionalDoubleValue y = OptionalDoubleValue.of(b);
        return same(a, b) || !x.empty() && !y.empty() && Math.abs(x.value() - y.value()) < 1e-9;
    }

    /** Whether the device holds what was written: the same value, or a number that the device rounded. */
    static boolean holds(BACnetValue now, BACnetValue written) {
        if (same(now, written)) {
            return true;
        }
        boolean decimal = now instanceof BACnetValue.Real || now instanceof BACnetValue.DoubleValue;
        OptionalDoubleValue a = OptionalDoubleValue.of(now);
        OptionalDoubleValue b = OptionalDoubleValue.of(written);
        return !a.empty() && !b.empty() && Math.abs(a.value() - b.value()) < (decimal ? ROUNDING : 1e-9);
    }
}
