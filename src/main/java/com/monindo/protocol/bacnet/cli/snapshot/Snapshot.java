package com.monindo.protocol.bacnet.cli.snapshot;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import com.monindo.protocol.bacnet.json.JsonLimits;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The properties of the objects of some devices at one time: the {@code bacnet-snapshot/1} document that
 * {@code bacnet snapshot} writes, and that {@code diff} and {@code sim --from} read. Immutable.
 *
 * @param taken when the snapshot was taken, ISO-8601 in UTC
 * @param site the site profile of the run, if any
 * @param devices the devices, in the order of the run
 */
public record Snapshot(String taken, Optional<String> site, List<Device> devices) {

    /** The schema of the document. */
    public static final String SCHEMA = "bacnet-snapshot/1";
    /** The largest document that the commands read: 64 MiB. */
    public static final int MAX_CHARS = 64 << 20;
    /** The bounds of the JSON reader for a document. */
    static final JsonReader.Limits LIMITS = new JsonReader.Limits(MAX_CHARS, 32, 20_000_000, 1 << 20);
    /** The bounds of one value. */
    static final JsonLimits VALUE = new JsonLimits(1 << 20, 32, 100_000, 256 * 1024);

    /** Copies the list. */
    public Snapshot {
        Objects.requireNonNull(taken, "taken");
        Objects.requireNonNull(site, "site");
        devices = List.copyOf(devices);
    }

    /**
     * One device.
     *
     * @param instance the device instance
     * @param address the address of the device as the cache writes it, if known
     * @param objects the objects, in the order of the Object_List
     * @param truncated whether objects were left out at the bound of the run
     * @param error why the device could not be read, if it could not
     */
    public record Device(int instance, Optional<String> address, List<Item> objects, boolean truncated,
            Optional<String> error) {

        /** Copies the list. */
        public Device {
            Objects.requireNonNull(address, "address");
            objects = List.copyOf(objects);
            Objects.requireNonNull(error, "error");
        }

        /** The object with this identifier, if the device has it. */
        public Optional<Item> object(ObjectIdentifier id) {
            return objects.stream().filter(o -> o.id().equals(id)).findFirst();
        }
    }

    /**
     * One object.
     *
     * @param id the object
     * @param method how the properties were read: {@code all}, {@code property-list} or {@code common}
     * @param values the values, by property name, in the order of the device
     * @param errors the errors of the properties that the device did not give, by property name: {@code class:code}
     */
    public record Item(ObjectIdentifier id, String method, Map<String, BACnetValue> values,
            Map<String, String> errors) {

        /** Copies the maps, in their order. */
        public Item {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(method, "method");
            values = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(values));
            errors = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(errors));
        }

        /** The value of a property, if the object has it. */
        public Optional<BACnetValue> value(PropertyIdentifier p) {
            return Optional.ofNullable(values.get(key(p)));
        }
    }

    /** The name of a property in a snapshot: its name, or its number when it has no name. */
    public static String key(PropertyIdentifier p) {
        return p.isKnown() ? p.name() : Long.toString(p.value());
    }

    /**
     * The JSON text of the document.
     *
     * @return the text, on several lines
     */
    public String toJson() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        doc.put("taken", taken);
        doc.put("site", site.orElse(null));
        List<Object> list = new ArrayList<>();
        for (Device d : devices) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("device", d.instance());
            m.put("address", d.address().orElse(null));
            m.put("error", d.error().orElse(null));
            m.put("truncated", d.truncated());
            List<Object> objects = new ArrayList<>();
            for (Item o : d.objects()) {
                Map<String, Object> om = new LinkedHashMap<>();
                om.put("object", Values.object(o.id()));
                om.put("method", o.method());
                Map<String, Object> values = new LinkedHashMap<>();
                o.values().forEach((k, v) -> values.put(k, Values.json(v)));
                om.put("properties", values);
                om.put("errors", new LinkedHashMap<>(o.errors()));
                objects.add(om);
            }
            m.put("objects", objects);
            list.add(m);
        }
        doc.put("devices", list);
        return Json.write(doc, true);
    }

    /**
     * Reads a document.
     *
     * @param text the JSON text
     * @param where the name of the file, for the messages
     * @return the snapshot
     * @throws CliException with {@link ExitCode#USAGE} when the text is not a valid document
     */
    public static Snapshot parse(String text, String where) {
        Map<String, Object> doc;
        try {
            doc = JsonReader.readObject(text, LIMITS);
        } catch (JsonException e) {
            throw new CliException(ExitCode.USAGE, where + " is not valid JSON: " + Text.oneLine(e.getMessage()));
        }
        if (!SCHEMA.equals(doc.get("schema"))) {
            throw new CliException(ExitCode.USAGE, where + " is not a " + SCHEMA + " document");
        }
        String taken = string(doc.get("taken"), where, "taken");
        Optional<String> site = doc.get("site") == null ? Optional.empty()
                : Optional.of(string(doc.get("site"), where, "site"));
        List<Device> devices = new ArrayList<>();
        for (Object d : list(doc.get("devices"), where, "devices")) {
            Map<?, ?> m = map(d, where, "a device");
            int instance = integer(m.get("device"), where, "device", 4_194_303);
            String at = where + ", device " + instance;
            List<Item> objects = new ArrayList<>();
            for (Object o : list(m.get("objects"), at, "objects")) {
                Map<?, ?> om = map(o, at, "an object");
                ObjectIdentifier id;
                try {
                    id = ObjectNames.identifier(string(om.get("object"), at, "object"));
                } catch (CliException e) {
                    throw new CliException(ExitCode.USAGE, at + ": " + e.getMessage());
                }
                String oat = at + ", " + Values.object(id);
                Map<String, BACnetValue> values = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : map(om.get("properties"), oat, "properties").entrySet()) {
                    try {
                        values.put((String) e.getKey(), BACnetJson.readValue(Json.write(e.getValue(), false), VALUE));
                    } catch (JsonFormatException | IllegalArgumentException ex) {
                        throw new CliException(ExitCode.USAGE, oat + ", " + e.getKey() + ": not a value: "
                                + Text.oneLine(ex.getMessage()));
                    }
                }
                Map<String, String> errors = new LinkedHashMap<>();
                if (om.get("errors") != null) {
                    for (Map.Entry<?, ?> e : map(om.get("errors"), oat, "errors").entrySet()) {
                        errors.put((String) e.getKey(), string(e.getValue(), oat, "an error"));
                    }
                }
                objects.add(new Item(id, om.get("method") == null ? "all" : string(om.get("method"), oat, "method"),
                        values, errors));
            }
            devices.add(new Device(instance, m.get("address") == null ? Optional.empty()
                    : Optional.of(string(m.get("address"), at, "address")), objects,
                    Boolean.TRUE.equals(m.get("truncated")), m.get("error") == null ? Optional.empty()
                    : Optional.of(Json.write(m.get("error"), false))));
        }
        return new Snapshot(taken, site, devices);
    }

    private static String string(Object o, String where, String field) {
        if (o instanceof String s) {
            return s;
        }
        throw new CliException(ExitCode.USAGE, where + ": " + field + " is not a text");
    }

    private static List<?> list(Object o, String where, String field) {
        if (o instanceof List<?> l) {
            return l;
        }
        throw new CliException(ExitCode.USAGE, where + ": " + field + " is not a list");
    }

    private static Map<?, ?> map(Object o, String where, String field) {
        if (o instanceof Map<?, ?> m) {
            return m;
        }
        throw new CliException(ExitCode.USAGE, where + ": " + field + " is not an object");
    }

    private static int integer(Object o, String where, String field, int max) {
        long v;
        if (o instanceof Long l) {
            v = l;
        } else if (o instanceof BigDecimal d && d.scale() <= 0 && d.compareTo(BigDecimal.valueOf(max)) <= 0) {
            v = d.longValue();
        } else {
            throw new CliException(ExitCode.USAGE, where + ": " + field + " is not a number");
        }
        if (v < 0 || v > max) {
            throw new CliException(ExitCode.USAGE, where + ": " + field + " is out of range");
        }
        return (int) v;
    }
}
