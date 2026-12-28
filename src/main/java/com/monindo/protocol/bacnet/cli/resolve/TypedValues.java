package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.Ascii;
import java.util.Optional;

/** Values that carry their datatype in the text, for the requests that no property gives a datatype to. */
public final class TypedValues {

    /** The forms, for the messages. */
    public static final String FORMS = "a number (a REAL), active, inactive, true, false, null, or TYPE:VALUE with the "
            + "type real, double, unsigned, integer, enumerated or text";

    private TypedValues() {
    }

    /**
     * Reads a value.
     *
     * @param text the text
     * @return the value, or empty when the text is none of the {@link #FORMS}
     */
    public static Optional<BACnetValue> parse(String text) {
        String t = Ascii.lower(text.strip());
        switch (t) {
            case "null":
                return Optional.of(BACnetValue.Null.INSTANCE);
            case "active":
                return Optional.of(new BACnetValue.Enumerated(1));
            case "inactive":
                return Optional.of(new BACnetValue.Enumerated(0));
            case "true":
                return Optional.of(new BACnetValue.Bool(true));
            case "false":
                return Optional.of(new BACnetValue.Bool(false));
            default:
                break;
        }
        int colon = t.indexOf(':');
        if (colon < 0) {
            return real(t);
        }
        String v = t.substring(colon + 1);
        return switch (t.substring(0, colon)) {
            case "real" -> real(v);
            case "double" -> ValueParser.decimal(v) ? Optional.of(new BACnetValue.DoubleValue(Double.parseDouble(v)))
                    : Optional.empty();
            case "unsigned" -> whole(v, 0, 0xFFFF_FFFFL).map(BACnetValue.Unsigned::new);
            case "enumerated" -> whole(v, 0, 0xFFFF_FFFFL).map(BACnetValue.Enumerated::new);
            case "integer" -> whole(v, Integer.MIN_VALUE, Integer.MAX_VALUE).map(BACnetValue.Signed::new);
            case "text" -> Optional.of(BACnetValue.CharacterString.of(text.strip().substring(colon + 1)));
            default -> Optional.empty();
        };
    }

    private static Optional<BACnetValue> real(String t) {
        if (!ValueParser.decimal(t)) {
            return Optional.empty();
        }
        float f = Float.parseFloat(t);
        return Float.isFinite(f) ? Optional.of(new BACnetValue.Real(f)) : Optional.empty();
    }

    private static Optional<Long> whole(String t, long min, long max) {
        if (!t.matches("-?[0-9]{1,10}")) {
            return Optional.empty();
        }
        long n = Long.parseLong(t);
        return n >= min && n <= max ? Optional.of(n) : Optional.empty();
    }
}
