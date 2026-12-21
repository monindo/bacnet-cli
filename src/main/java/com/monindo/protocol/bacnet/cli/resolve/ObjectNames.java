package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Objects as the user writes them: {@code analog-input,1}, {@code analog-input:1}, {@code ai:1}, {@code AI1}, a
 * number pair {@code 0,1}, or an Object_Name. Abbreviations: {@code ai ao av bi bo bv mi mo mv dev}, and the initials
 * of every other standard type that no other type shares ({@link #ABBREVIATIONS}).
 */
public final class ObjectNames {

    /** The abbreviation of each object type, sorted by abbreviation. */
    public static final Map<String, ObjectType> ABBREVIATIONS = abbreviations();

    private static final Pattern PAIR = Pattern.compile("([A-Za-z0-9-]+)[,:]([0-9]{1,7})");
    private static final Pattern SHORT = Pattern.compile("([A-Za-z]{1,8})([0-9]{1,7})");

    private ObjectNames() {
    }

    /** An object: its identifier, or a name to look up. */
    public sealed interface ObjectRef {
        /**
         * An object by its identifier.
         *
         * @param id the identifier
         */
        record Id(ObjectIdentifier id) implements ObjectRef {
        }

        /**
         * An object by its Object_Name.
         *
         * @param name the name
         */
        record Name(String name) implements ObjectRef {
        }
    }

    private static Map<String, ObjectType> abbreviations() {
        Map<String, ObjectType> fixed = new LinkedHashMap<>();
        fixed.put("ai", ObjectType.ANALOG_INPUT);
        fixed.put("ao", ObjectType.ANALOG_OUTPUT);
        fixed.put("av", ObjectType.ANALOG_VALUE);
        fixed.put("bi", ObjectType.BINARY_INPUT);
        fixed.put("bo", ObjectType.BINARY_OUTPUT);
        fixed.put("bv", ObjectType.BINARY_VALUE);
        fixed.put("mi", ObjectType.MULTI_STATE_INPUT);
        fixed.put("mo", ObjectType.MULTI_STATE_OUTPUT);
        fixed.put("mv", ObjectType.MULTI_STATE_VALUE);
        fixed.put("dev", ObjectType.DEVICE);
        Map<String, ObjectType> initials = new HashMap<>();
        Set<String> shared = new HashSet<>(fixed.keySet());
        for (ObjectType t : ObjectType.known()) {
            StringBuilder sb = new StringBuilder();
            for (String word : t.name().split("-")) {
                if (!word.isEmpty()) {
                    sb.append(word.charAt(0));
                }
            }
            String a = sb.toString();
            if (fixed.containsValue(t) && !a.startsWith("ms")) {
                continue;
            }
            if (initials.putIfAbsent(a, t) != null) {
                shared.add(a);
            }
        }
        Map<String, ObjectType> all = new TreeMap<>(fixed);
        initials.forEach((a, t) -> {
            if (!shared.contains(a) && ObjectType.byName(a).isEmpty()) {
                all.put(a, t);
            }
        });
        return Collections.unmodifiableMap(all);
    }

    /**
     * Reads an object.
     *
     * @param text what the user wrote
     * @return the identifier, or the name to look up
     * @throws CliException with {@link ExitCode#USAGE} for a type that is not known or an instance out of range
     */
    public static ObjectRef parse(String text) {
        String t = text.strip();
        Matcher pair = PAIR.matcher(t);
        if (pair.matches()) {
            return new ObjectRef.Id(id(type(pair.group(1), text), pair.group(2), text));
        }
        Matcher shortForm = SHORT.matcher(t);
        if (shortForm.matches()) {
            ObjectType type = ABBREVIATIONS.get(Ascii.lower(shortForm.group(1)));
            if (type != null) {
                return new ObjectRef.Id(id(type, shortForm.group(2), text));
            }
        }
        if (t.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "an object is empty: give analog-input,1, ai:1, AI1 or its name");
        }
        return new ObjectRef.Name(text);
    }

    /**
     * Reads an object that must be given by its identifier.
     *
     * @param text what the user wrote
     * @return the identifier
     * @throws CliException with {@link ExitCode#USAGE} if the text is not an identifier
     */
    public static ObjectIdentifier identifier(String text) {
        if (parse(text) instanceof ObjectRef.Id id) {
            return id.id();
        }
        throw new CliException(ExitCode.USAGE, "'" + Text.escape(text) + "' is not an object: give analog-input,1, "
                + "ai:1 or AI1");
    }

    /**
     * Reads an object type: its name, its abbreviation or its number.
     *
     * @param text the type
     * @return the type
     * @throws CliException with {@link ExitCode#USAGE} if no type has this name
     */
    public static ObjectType type(String text) {
        return type(text, text);
    }

    private static ObjectType type(String text, String whole) {
        String t = Ascii.lower(text);
        if (t.matches("[0-9]{1,4}")) {
            int n = Integer.parseInt(t);
            if (n <= ObjectType.MAX_VALUE) {
                return ObjectType.of(n);
            }
        }
        Optional<ObjectType> byName = ObjectType.byName(t);
        if (byName.isPresent()) {
            return byName.get();
        }
        ObjectType abbreviated = ABBREVIATIONS.get(t);
        if (abbreviated != null) {
            return abbreviated;
        }
        throw new CliException(ExitCode.USAGE, "'" + Text.escape(whole) + "': unknown object type '" + Text.escape(text)
                + "'");
    }

    private static ObjectIdentifier id(ObjectType type, String instance, String whole) {
        int n = Integer.parseInt(instance);
        if (n > ObjectIdentifier.MAX_INSTANCE) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(whole) + "': the instance must be 0 to "
                    + ObjectIdentifier.MAX_INSTANCE);
        }
        return new ObjectIdentifier(type, n);
    }
}
