package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import com.monindo.protocol.bacnet.json.JsonLimits;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.PropertyDatatypes;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Values as the user writes them, read with the datatype of the property: {@code 21.5}, {@code active},
 * {@code inactive}, {@code 1}, {@code 0}, a state number or a state text, a text, {@code null}. With
 * {@code --json-value}, the JSON form of bacnet-common: the typed form of the datatype, or the generic form.
 */
public final class ValueParser {

    /** The limits of a JSON value on the command line. */
    public static final JsonLimits JSON_LIMITS = new JsonLimits(64 * 1024, 32, 10_000, 16 * 1024);

    private static final BigInteger UNSIGNED_MAX = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);

    private ValueParser() {
    }

    /**
     * The datatype of a property, when the standard gives it.
     *
     * @param type the object type
     * @param property the property
     * @param index the array index, if any
     * @return the datatype, or empty
     */
    public static Optional<Datatype<?>> datatype(ObjectType type, PropertyIdentifier property, OptionalLong index) {
        return PropertyDatatypes.of(type, property, index);
    }

    /**
     * Whether a value needs the State_Text of the object: a state text for the Present_Value of a multi-state object.
     *
     * @param type the object type
     * @param property the property
     * @param text the value as the user wrote it
     * @return {@code true} when the text is not a number and the property is a state number
     */
    public static boolean needsStateTexts(ObjectType type, PropertyIdentifier property, String text) {
        return Values.multiState(type) && stateProperty(property) && !text.strip().matches("[0-9]+")
                && !Ascii.equalsIgnoreCase(text.strip(), "null");
    }

    /**
     * Reads a value.
     *
     * @param type the object type
     * @param property the property
     * @param index the array index, if any
     * @param text the value as the user wrote it
     * @param json whether the text is the JSON form ({@code --json-value})
     * @param stateTexts the State_Text of a multi-state object, text 1 first; empty if not read
     * @return the value
     * @throws CliException with {@link ExitCode#USAGE} if the text is not a value of the datatype, or the datatype is not
     *         known and the text is not JSON
     */
    public static BACnetValue parse(ObjectType type, PropertyIdentifier property, OptionalLong index, String text,
            boolean json, List<String> stateTexts) {
        Optional<Datatype<?>> dt = datatype(type, property, index);
        if (json) {
            return fromJson(dt, text, property);
        }
        String t = text.strip();
        if (Ascii.equalsIgnoreCase(t, "null")) {
            return BACnetValue.Null.INSTANCE;
        }
        if (dt.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "the datatype of " + property.name() + " is not known for "
                    + type.name() + ": give the value with --json-value");
        }
        String name = dt.get().name();
        return switch (name) {
            case "Real" -> new BACnetValue.Real(real(t, property));
            case "Double" -> new BACnetValue.DoubleValue(number(t, property));
            case "Unsigned", "Unsigned8", "Unsigned16", "Unsigned32" -> {
                if (Values.multiState(type) && stateProperty(property) && !t.matches("[0-9]+")) {
                    yield new BACnetValue.Unsigned(state(t, stateTexts));
                }
                yield new BACnetValue.Unsigned(unsigned(t, property));
            }
            case "Integer" -> new BACnetValue.Signed(signed(t, property));
            case "Boolean" -> new BACnetValue.Bool(bool(t, property));
            case "Enumerated" -> new BACnetValue.Enumerated(enumerated(type, property, t));
            case "CharacterString" -> BACnetValue.CharacterString.of(text);
            default -> throw new CliException(ExitCode.USAGE, property.name() + " is a " + name
                    + ": give the value with --json-value, in the JSON form");
        };
    }

    private static boolean stateProperty(PropertyIdentifier p) {
        return p.equals(PropertyIdentifier.PRESENT_VALUE) || p.equals(PropertyIdentifier.RELINQUISH_DEFAULT);
    }

    private static BACnetValue fromJson(Optional<Datatype<?>> dt, String text, PropertyIdentifier property) {
        JsonFormatException typed = null;
        if (dt.isPresent()) {
            try {
                return typed(dt.get(), text);
            } catch (JsonFormatException e) {
                typed = e;
            }
        }
        try {
            return BACnetJson.readValue(text, JSON_LIMITS);
        } catch (JsonFormatException e) {
            JsonFormatException shown = typed != null ? typed : e;
            throw new CliException(ExitCode.USAGE, "--json-value: not a value of " + property.name()
                    + dt.map(d -> " (" + d.name() + ")").orElse("") + ": " + Text.oneLine(shown.getMessage()));
        }
    }

    private static <T> BACnetValue typed(Datatype<T> dt, String text) throws JsonFormatException {
        return dt.encode(BACnetJson.read(dt, text, JSON_LIMITS));
    }

    private static float real(String t, PropertyIdentifier p) {
        double d = number(t, p);
        float f = (float) d;
        if (Double.isFinite(d) && Float.isInfinite(f)) {
            throw bad(t, p, "a REAL, at most 3.4e38");
        }
        return f;
    }

    private static double number(String t, PropertyIdentifier p) {
        if (!decimal(t)) {
            switch (Ascii.lower(t)) {
                case "nan" -> {
                    return Double.NaN;
                }
                case "inf", "+inf" -> {
                    return Double.POSITIVE_INFINITY;
                }
                case "-inf" -> {
                    return Double.NEGATIVE_INFINITY;
                }
                default -> throw bad(t, p, "a number");
            }
        }
        return Double.parseDouble(t);
    }

    /**
     * Whether the text is a decimal number: a sign, at most 40 digits before and after the point, at least one
     * digit, and an exponent of at most 3 digits.
     */
    public static boolean decimal(String t) {
        int i = 0;
        int n = t.length();
        if (i < n && (t.charAt(i) == '-' || t.charAt(i) == '+')) {
            i++;
        }
        int whole = digits(t, i);
        i += whole;
        int fraction = 0;
        if (i < n && t.charAt(i) == '.') {
            fraction = digits(t, ++i);
            i += fraction;
        }
        if (whole + fraction == 0 || whole > 40 || fraction > 40) {
            return false;
        }
        if (i < n && (t.charAt(i) == 'e' || t.charAt(i) == 'E')) {
            i++;
            if (i < n && (t.charAt(i) == '-' || t.charAt(i) == '+')) {
                i++;
            }
            int exponent = digits(t, i);
            if (exponent == 0 || exponent > 3) {
                return false;
            }
            i += exponent;
        }
        return i == n;
    }

    private static int digits(String t, int from) {
        int i = from;
        while (i < t.length() && t.charAt(i) >= '0' && t.charAt(i) <= '9') {
            i++;
        }
        return i - from;
    }

    private static long unsigned(String t, PropertyIdentifier p) {
        if (!t.matches("[0-9]{1,20}")) {
            throw bad(t, p, "a number 0 or more");
        }
        BigInteger v = new BigInteger(t);
        if (v.compareTo(UNSIGNED_MAX) > 0) {
            throw bad(t, p, "a number of at most 64 bits");
        }
        return v.longValue();
    }

    private static long signed(String t, PropertyIdentifier p) {
        if (!t.matches("[-+]?[0-9]{1,19}")) {
            throw bad(t, p, "a whole number");
        }
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            throw bad(t, p, "a whole number of at most 64 bits");
        }
    }

    private static boolean bool(String t, PropertyIdentifier p) {
        return switch (Ascii.lower(t)) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> throw bad(t, p, "true or false");
        };
    }

    private static long enumerated(ObjectType type, PropertyIdentifier p, String t) {
        if (t.matches("[0-9]{1,10}")) {
            long v = Long.parseLong(t);
            if (v > 0xFFFF_FFFFL) {
                throw bad(t, p, "an enumeration of at most 32 bits");
            }
            return v;
        }
        String name = Ascii.lower(t).replace('_', '-');
        Names.Kind kind = Values.binary(type) && (stateProperty(p) || p.name().equals("feedback-value"))
                ? Names.Kind.BINARY_PV
                : switch (p.name()) {
                    case "units" -> Names.Kind.UNITS;
                    case "reliability" -> Names.Kind.RELIABILITY;
                    case "event-state" -> Names.Kind.EVENT_STATE;
                    case "polarity" -> Names.Kind.POLARITY;
                    case "system-status" -> Names.Kind.DEVICE_STATUS;
                    default -> null;
                };
        if (kind != null) {
            Optional<Long> v = Names.value(kind, name);
            if (v.isPresent()) {
                return v.get();
            }
            throw bad(t, p, kind == Names.Kind.BINARY_PV ? "active, inactive, 1 or 0" : "a name of the standard, "
                    + "such as " + Names.of(kind, kind == Names.Kind.UNITS ? 62 : 0).orElse("0") + ", or a number");
        }
        throw bad(t, p, "a number");
    }

    private static long state(String t, List<String> stateTexts) {
        if (stateTexts.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(t) + "' is not a state number, and the object "
                    + "has no State_Text: give the state number");
        }
        List<Integer> found = new ArrayList<>();
        for (int i = 0; i < stateTexts.size(); i++) {
            if (stateTexts.get(i).equals(t)) {
                return i + 1L;
            }
            if (Ascii.equalsIgnoreCase(stateTexts.get(i), t)) {
                found.add(i + 1);
            }
        }
        if (found.size() == 1) {
            return found.get(0);
        }
        throw new CliException(ExitCode.USAGE, "'" + Text.escape(t) + "' is not one state text of the object: give "
                + "the state number. The states: " + states(stateTexts));
    }

    private static String states(List<String> texts) {
        List<String> s = new ArrayList<>();
        for (int i = 0; i < Math.min(texts.size(), Values.MAX_LIST); i++) {
            s.add((i + 1) + "=" + Text.oneLine(texts.get(i)));
        }
        return String.join(", ", s) + (texts.size() > Values.MAX_LIST ? ", …" : "");
    }

    private static CliException bad(String t, PropertyIdentifier p, String expected) {
        return new CliException(ExitCode.USAGE, "'" + Text.escape(t) + "' is not a value of " + p.name()
                + ": expected " + expected);
    }
}
