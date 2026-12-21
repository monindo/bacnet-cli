package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Parse;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;
import java.util.Optional;

/**
 * Turns the text of a source, or of the configuration file, into a Present_Value of an object: REAL for an analog
 * object, BinaryPV for a binary object, a state number for a multi-state object. A text that does not fit gives a
 * failure with Reliability unreliable-other, never an exception.
 */
final class PointValues {

    private PointValues() {
    }

    /**
     * A value written in the configuration file.
     *
     * @param shape the object
     * @param text the text
     * @return the value, or empty when the text is not a value of the object
     */
    static Optional<BACnetValue> of(Shape shape, String text) {
        String t = text.strip();
        if (shape.analog()) {
            return number(t).flatMap(PointValues::real);
        }
        if (shape.binary()) {
            return binary(shape, t);
        }
        return state(shape, t);
    }

    /**
     * The value of one run of a source.
     *
     * @param shape the object
     * @param parse how to read the text
     * @param text the output of the program, the content of the file or the HTTP answer
     * @param scale the factor of a number
     * @param offset what is added to a number after the factor
     * @return the reading
     */
    static Reading read(Shape shape, Parse parse, String text, double scale, double offset) {
        if (parse == Parse.JSON) {
            Object json;
            try {
                json = JsonReader.read(text.strip(), JsonReader.Limits.DEFAULT);
            } catch (JsonException e) {
                return Reading.failure(Reading.UNRELIABLE_OTHER, "the output is not JSON");
            }
            return json(shape, json, scale, offset);
        }
        String t = text.strip();
        if (t.isEmpty()) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the output is empty");
        }
        if (t.indexOf('\n') >= 0 || t.indexOf('\r') >= 0) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the output has more than one line");
        }
        return switch (parse) {
            case NUMBER -> number(t).map(d -> numeric(shape, d, scale, offset))
                    .orElseGet(() -> Reading.failure(Reading.UNRELIABLE_OTHER, "the output is not a number"));
            case BOOLEAN -> bool(t).map(b -> numeric(shape, b ? 1 : 0, 1, 0))
                    .orElseGet(() -> Reading.failure(Reading.UNRELIABLE_OTHER, "the output is not true or false"));
            default -> text(shape, t, scale, offset);
        };
    }

    /**
     * The value at a JSON pointer, or a whole JSON answer.
     *
     * @param shape the object
     * @param json a value of the JSON reader
     * @param scale the factor of a number
     * @param offset what is added to a number after the factor
     * @return the reading
     */
    static Reading json(Shape shape, Object json, double scale, double offset) {
        if (json instanceof Map<?, ?> m) {
            int reliability = Reading.NO_FAULT;
            Object r = m.get("reliability");
            if (r != null) {
                Optional<Integer> n = reliability(r);
                if (n.isEmpty()) {
                    return Reading.failure(Reading.UNRELIABLE_OTHER, "the reliability is not a known name");
                }
                reliability = n.get();
            }
            Object v = m.get("value");
            if (v == null || v instanceof Map || v instanceof java.util.List) {
                return reliability != Reading.NO_FAULT
                        ? Reading.failure(reliability, "the source reports " + name(reliability))
                        : Reading.failure(Reading.UNRELIABLE_OTHER, "the JSON object has no value");
            }
            Reading value = json(shape, v, scale, offset);
            if (value.failed() || reliability == Reading.NO_FAULT) {
                return value;
            }
            return Reading.of(value.value().get(), reliability, "the source reports " + name(reliability));
        }
        if (json instanceof Boolean b) {
            return numeric(shape, b ? 1 : 0, 1, 0);
        }
        if (json instanceof Long || json instanceof BigInteger || json instanceof BigDecimal) {
            double d = new BigDecimal(json.toString()).doubleValue();
            return numeric(shape, d, scale, offset);
        }
        if (json instanceof String s) {
            return s.isBlank() ? Reading.failure(Reading.UNRELIABLE_OTHER, "the value is empty")
                    : text(shape, s.strip(), scale, offset);
        }
        return Reading.failure(Reading.UNRELIABLE_OTHER, "the JSON value is not a number, a boolean or a text");
    }

    private static Optional<Integer> reliability(Object r) {
        if (r instanceof Long n && n >= 0 && n <= 65_535) {
            return Optional.of(n.intValue());
        }
        if (r instanceof String s) {
            return Names.value(Names.Kind.RELIABILITY, Ascii.lower(s.strip())).map(Long::intValue);
        }
        return Optional.empty();
    }

    /** The name of a Reliability, or its number. */
    static String name(int reliability) {
        return Names.of(Names.Kind.RELIABILITY, reliability).orElse(Integer.toString(reliability));
    }

    /** A text: a number, a boolean word, a state text or the active or inactive text. */
    private static Reading text(Shape shape, String t, double scale, double offset) {
        Optional<Double> n = number(t);
        if (n.isPresent()) {
            return numeric(shape, n.get(), scale, offset);
        }
        if (shape.analog()) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the output is not a number");
        }
        Optional<BACnetValue> v = shape.binary() ? binary(shape, t) : state(shape, t);
        return v.map(Reading::of).orElseGet(() -> Reading.failure(Reading.UNRELIABLE_OTHER,
                "the output is not a state of the object"));
    }

    /** A number for the object: scaled for an analog object, 0 or 1 for a binary one, a state number otherwise. */
    /** The number as a whole number, when it is one and fits a {@code long}. */
    private static Optional<Long> whole(double d) {
        if (!Double.isFinite(d)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new BigDecimal(d).longValueExact());
        } catch (ArithmeticException e) {
            return Optional.empty();
        }
    }

    private static Reading numeric(Shape shape, double d, double scale, double offset) {
        if (shape.analog()) {
            double v = d * scale + offset;
            return real(v).map(Reading::of).orElseGet(() -> Reading.failure(Reading.UNRELIABLE_OTHER,
                    "the number does not fit a REAL"));
        }
        Optional<Long> whole = whole(d);
        if (shape.binary()) {
            if (whole.isPresent() && (whole.get() == 0 || whole.get() == 1)) {
                return Reading.of(new BACnetValue.Enumerated(whole.get().intValue()));
            }
            return Reading.failure(Reading.UNRELIABLE_OTHER, "a binary value is 0 or 1");
        }
        if (whole.isPresent() && whole.get() >= 1 && whole.get() <= shape.states().size()) {
            return Reading.of(new BACnetValue.Unsigned(whole.get()));
        }
        return Reading.failure(Reading.UNRELIABLE_OTHER, "the state number is not from 1 to " + shape.states().size());
    }

    private static Optional<Double> number(String t) {
        if (!ValueParser.decimal(t)) {
            return Optional.empty();
        }
        double d = Double.parseDouble(t);
        return Double.isFinite(d) ? Optional.of(d) : Optional.empty();
    }

    private static Optional<BACnetValue> real(double v) {
        if (!Double.isFinite(v) || Math.abs(v) > Float.MAX_VALUE) {
            return Optional.empty();
        }
        return Optional.of(new BACnetValue.Real((float) v));
    }

    private static Optional<Boolean> bool(String t) {
        return switch (Ascii.lower(t)) {
            case "true", "1", "active", "on" -> Optional.of(Boolean.TRUE);
            case "false", "0", "inactive", "off" -> Optional.of(Boolean.FALSE);
            default -> Optional.empty();
        };
    }

    private static Optional<BACnetValue> binary(Shape shape, String t) {
        Optional<Boolean> b = bool(t);
        if (b.isEmpty() && shape.activeText().isPresent()) {
            if (Ascii.equalsIgnoreCase(t, shape.activeText().get())) {
                b = Optional.of(Boolean.TRUE);
            } else if (Ascii.equalsIgnoreCase(t, shape.inactiveText().orElse(""))) {
                b = Optional.of(Boolean.FALSE);
            }
        }
        return b.map(x -> new BACnetValue.Enumerated(x ? 1 : 0));
    }

    private static Optional<BACnetValue> state(Shape shape, String t) {
        if (!t.isEmpty() && t.length() <= 9 && t.chars().allMatch(c -> c >= '0' && c <= '9')) {
            int n = Integer.parseInt(t);
            return n >= 1 && n <= shape.states().size() ? Optional.of(new BACnetValue.Unsigned(n)) : Optional.empty();
        }
        for (int i = 0; i < shape.states().size(); i++) {
            if (shape.states().get(i).equals(t)) {
                return Optional.of(new BACnetValue.Unsigned(i + 1L));
            }
        }
        for (int i = 0; i < shape.states().size(); i++) {
            if (Ascii.equalsIgnoreCase(shape.states().get(i), t)) {
                return Optional.of(new BACnetValue.Unsigned(i + 1L));
            }
        }
        return Optional.empty();
    }
}
