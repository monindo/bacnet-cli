package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Properties as the user writes them: the standard name ({@code present-value}), a short form ({@code pv}), or the
 * number. Names are not case-sensitive, and {@code _} is the same as {@code -}.
 */
public final class PropertyNames {

    /** The short forms, sorted. */
    public static final Map<String, PropertyIdentifier> SHORT = Collections.unmodifiableMap(new TreeMap<>(Map.of(
            "pv", PropertyIdentifier.PRESENT_VALUE,
            "sf", PropertyIdentifier.STATUS_FLAGS,
            "pa", PropertyIdentifier.PRIORITY_ARRAY,
            "rd", PropertyIdentifier.RELINQUISH_DEFAULT,
            "oos", PropertyIdentifier.OUT_OF_SERVICE,
            "name", PropertyIdentifier.OBJECT_NAME,
            "desc", PropertyIdentifier.DESCRIPTION)));

    private PropertyNames() {
    }

    /**
     * Reads a property.
     *
     * @param text what the user wrote
     * @return the property
     * @throws CliException with {@link ExitCode#USAGE} if no property has this name, or the number is out of range
     */
    public static PropertyIdentifier parse(String text) {
        String t = Ascii.lower(text.strip()).replace('_', '-');
        if (t.matches("[0-9]{1,10}")) {
            long n = Long.parseLong(t);
            if (n <= PropertyIdentifier.MAX_VALUE) {
                return PropertyIdentifier.of(n);
            }
        }
        PropertyIdentifier s = SHORT.get(t);
        if (s != null) {
            return s;
        }
        Optional<PropertyIdentifier> p = PropertyIdentifier.byName(t);
        if (p.isPresent()) {
            return p.get();
        }
        throw new CliException(ExitCode.USAGE, "unknown property '" + Text.escape(text) + "': give its name, such as "
                + "present-value, a short form (" + String.join(", ", SHORT.keySet()) + ") or its number");
    }
}
