package com.monindo.protocol.bacnet.cli.output;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.type.Address;
import com.monindo.protocol.bacnet.type.Recipient;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * BACnet values in the outputs. In JSON, a value is the generic JSON form of bacnet-common. In a table, a value is
 * text for a person: units, state texts and the names of the standard. The text is not escaped here: {@link Table}
 * escapes each cell.
 */
public final class Values {

    /** The most elements of a list that a table shows. */
    public static final int MAX_LIST = 32;

    private static final String[] STATUS_FLAGS = {"in-alarm", "fault", "overridden", "out-of-service"};

    private Values() {
    }

    /**
     * What a table needs to name a value: the units of an analog object, the state texts of a multi-state object,
     * the active and inactive texts of a binary object. Immutable.
     *
     * @param units the engineering units, when they were read
     * @param stateTexts the state texts, text 1 first; empty when they were not read
     * @param inactiveText the Inactive_Text, when it was read
     * @param activeText the Active_Text, when it was read
     */
    public record Labels(OptionalInt units, List<String> stateTexts, Optional<String> inactiveText,
            Optional<String> activeText) {

        /** No labels. */
        public static final Labels NONE = new Labels(OptionalInt.empty(), List.of(), Optional.empty(),
                Optional.empty());

        /** Copies the list. */
        public Labels {
            Objects.requireNonNull(units, "units");
            stateTexts = List.copyOf(stateTexts);
            Objects.requireNonNull(inactiveText, "inactiveText");
            Objects.requireNonNull(activeText, "activeText");
        }
    }

    /**
     * The JSON form of a value.
     *
     * @param value the value, or {@code null}
     * @return the generic JSON form, to put into a document; {@code null} stays {@code null}
     */
    public static Object json(BACnetValue value) {
        return value == null ? null : new Json.Raw(BACnetJson.write(value));
    }

    /**
     * A value as text for a table.
     *
     * @param type the object type
     * @param property the property
     * @param value the value
     * @param labels the units and texts of the object
     * @return the text
     */
    public static String display(ObjectType type, PropertyIdentifier property, BACnetValue value, Labels labels) {
        if (value instanceof BACnetValue.ValueList list) {
            List<String> items = new ArrayList<>();
            int n = 0;
            for (BACnetValue v : list.values()) {
                if (n++ == MAX_LIST) {
                    items.add("… " + (list.values().size() - MAX_LIST) + " more");
                    break;
                }
                items.add(display(type, property, v, labels));
            }
            return "[" + String.join(", ", items) + "]";
        }
        String name = property.name();
        boolean presentLike = name.equals("present-value") || name.equals("relinquish-default")
                || name.equals("priority-array") || name.equals("feedback-value") || name.equals("alarm-value");
        if (value instanceof BACnetValue.Enumerated e) {
            long v = e.value();
            if (presentLike && binary(type)) {
                String base = Names.of(Names.Kind.BINARY_PV, v).orElse(Long.toString(v));
                Optional<String> text = v == 0 ? labels.inactiveText() : v == 1 ? labels.activeText()
                        : Optional.empty();
                return text.filter(t -> !t.isEmpty()).map(t -> base + " (" + t + ")").orElse(base);
            }
            if (name.equals("object-type") && v >= 0 && v <= ObjectType.MAX_VALUE) {
                return ObjectType.of(v).name();
            }
            Names.Kind kind = switch (name) {
                case "units" -> Names.Kind.UNITS;
                case "reliability" -> Names.Kind.RELIABILITY;
                case "event-state" -> Names.Kind.EVENT_STATE;
                case "polarity" -> Names.Kind.POLARITY;
                case "system-status" -> Names.Kind.DEVICE_STATUS;
                case "backup-and-restore-state" -> Names.Kind.BACKUP_STATE;
                default -> null;
            };
            return kind == null ? Long.toString(v) : Names.of(kind, v).orElse(Long.toString(v));
        }
        if (value instanceof BACnetValue.Unsigned u && presentLike && multiState(type)) {
            long v = u.value();
            if (v >= 1 && v <= labels.stateTexts().size()) {
                return v + " (" + labels.stateTexts().get((int) v - 1) + ")";
            }
            return Long.toString(v);
        }
        if (value instanceof BACnetValue.Real r && (presentLike || name.equals("cov-increment")
                || name.startsWith("min-pres") || name.startsWith("max-pres") || name.endsWith("-limit"))) {
            return number(r.value()) + labels.units().stream().mapToObj(u -> " " + Names.of(Names.Kind.UNITS, u)
                    .orElse("units " + u)).findFirst().orElse("");
        }
        if (value instanceof BACnetValue.BitString b && name.equals("status-flags")) {
            List<String> set = new ArrayList<>();
            for (int i = 0; i < Math.min(b.length(), STATUS_FLAGS.length); i++) {
                if (b.get(i)) {
                    set.add(STATUS_FLAGS[i]);
                }
            }
            return set.isEmpty() ? "normal" : String.join(", ", set);
        }
        if (name.equals("time-synchronization-recipients") || name.equals("utc-time-synchronization-recipients")
                || name.equals("restart-notification-recipients")) {
            try {
                Recipient r = Recipient.TYPE.decode(value);
                return r instanceof Recipient.Unknown ? plain(value) : recipient(r);
            } catch (BACnetProtocolException e) {
                return plain(value);
            }
        }
        return plain(value);
    }

    /**
     * A recipient of notifications or of the time as text.
     *
     * @param r the recipient
     * @return {@code device:1001}, {@code 192.0.2.10:47808}, {@code net 5 mac 0a} or {@code unknown}
     */
    public static String recipient(Recipient r) {
        return switch (r) {
            case Recipient.OfDevice d -> "device:" + d.value().instance();
            case Recipient.OfAddress a -> address(a.value());
            case Recipient.Unknown u -> "unknown";
        };
    }

    private static String address(Address a) {
        byte[] mac = a.macAddress().octets();
        if (a.networkNumber() == 0 && mac.length == 6) {
            return (mac[0] & 0xFF) + "." + (mac[1] & 0xFF) + "." + (mac[2] & 0xFF) + "." + (mac[3] & 0xFF) + ":"
                    + (((mac[4] & 0xFF) << 8) | (mac[5] & 0xFF));
        }
        return "net " + a.networkNumber() + " mac " + (mac.length == 0 ? "(broadcast)" : HexFormat.of().formatHex(mac));
    }

    /**
     * A value as text, without labels.
     *
     * @param value the value
     * @return the text
     */
    public static String plain(BACnetValue value) {
        return switch (value) {
            case BACnetValue.Null n -> "null";
            case BACnetValue.Bool b -> Boolean.toString(b.value());
            case BACnetValue.Unsigned u -> Long.toUnsignedString(u.value());
            case BACnetValue.Signed s -> Long.toString(s.value());
            case BACnetValue.Real r -> number(r.value());
            case BACnetValue.DoubleValue d -> Double.toString(d.value());
            case BACnetValue.Enumerated e -> Long.toUnsignedString(e.value());
            case BACnetValue.CharacterString c -> c.text();
            case BACnetValue.OctetString o -> HexFormat.of().formatHex(o.octets());
            case BACnetValue.BitString b -> {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < b.length(); i++) {
                    sb.append(b.get(i) ? '1' : '0');
                }
                yield sb.toString();
            }
            case BACnetValue.Date d -> part(d.year(), 4) + "-" + part(d.month(), 2) + "-" + part(d.day(), 2);
            case BACnetValue.Time t -> part(t.hour(), 2) + ":" + part(t.minute(), 2) + ":" + part(t.second(), 2)
                    + "." + part(t.hundredths(), 2);
            case BACnetValue.ObjectId o -> object(o.value());
            case BACnetValue.ValueList l -> {
                List<String> items = new ArrayList<>();
                for (BACnetValue v : l.values().subList(0, Math.min(MAX_LIST, l.values().size()))) {
                    items.add(plain(v));
                }
                if (l.values().size() > MAX_LIST) {
                    items.add("… " + (l.values().size() - MAX_LIST) + " more");
                }
                yield "[" + String.join(", ", items) + "]";
            }
            default -> BACnetJson.write(value);
        };
    }

    /**
     * The elements of a BACnet array or list. A device encodes a list of one element as that element alone, and
     * the libraries decode it so: this method gives it back as a list of one.
     *
     * @param value the value of a property that is an array or a list
     * @return the elements, in order; one element when the value is not a {@code ValueList}
     */
    public static List<BACnetValue> elements(BACnetValue value) {
        return value instanceof BACnetValue.ValueList l ? l.values() : List.of(value);
    }

    /** An object identifier as the CLI writes it: {@code analog-input,1}. */
    public static String object(ObjectIdentifier id) {
        return id.type().name() + "," + id.instance();
    }

    private static String part(int v, int width) {
        if (v < 0) {
            return "*".repeat(width);
        }
        String digits = Integer.toString(v);
        return "0".repeat(Math.max(0, width - digits.length())) + digits;
    }

    /** A REAL without a trailing {@code .0} on whole numbers. */
    static String number(float f) {
        if (Float.isFinite(f) && Math.abs(f) < 1e15f && Float.compare(f, (float) Math.rint(f)) == 0) {
            return Long.toString((long) f);
        }
        return Float.toString(f);
    }

    /** Whether the Present_Value of the type is BACnetBinaryPV. */
    public static boolean binary(ObjectType type) {
        return type.equals(ObjectType.BINARY_INPUT) || type.equals(ObjectType.BINARY_OUTPUT)
                || type.equals(ObjectType.BINARY_VALUE);
    }

    /** Whether the Present_Value of the type is a state number. */
    public static boolean multiState(ObjectType type) {
        return type.equals(ObjectType.MULTI_STATE_INPUT) || type.equals(ObjectType.MULTI_STATE_OUTPUT)
                || type.equals(ObjectType.MULTI_STATE_VALUE);
    }

    /** Whether the Present_Value of the type is a REAL. */
    public static boolean analog(ObjectType type) {
        return type.equals(ObjectType.ANALOG_INPUT) || type.equals(ObjectType.ANALOG_OUTPUT)
                || type.equals(ObjectType.ANALOG_VALUE);
    }
}
