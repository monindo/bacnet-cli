package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** What the read commands share: batched reads, the JSON form of a result, the labels of a table, the exit code. */
final class Reads {

    /** The most property references in one call of {@code readBatch}. */
    static final int BATCH = 3000;

    private Reads() {
    }

    /**
     * Reads many properties of one device, in chunks of {@value #BATCH}.
     *
     * @param context the run
     * @param device the device
     * @param refs the objects and properties, in order
     * @return the results, in the order of {@code refs}
     */
    static List<PropertyResult> batch(Context context, DeviceIdentifier device,
            List<Map.Entry<ObjectIdentifier, PropertyReference>> refs) throws BACnetException, InterruptedException {
        Session session = context.session();
        List<PropertyResult> out = new ArrayList<>(refs.size());
        for (int start = 0; start < refs.size(); start += BATCH) {
            List<Map.Entry<ObjectIdentifier, PropertyReference>> chunk = refs.subList(start,
                    Math.min(refs.size(), start + BATCH));
            List<ReadAccessSpecification> specs = new ArrayList<>();
            ObjectIdentifier current = null;
            List<PropertyReference> props = new ArrayList<>();
            for (Map.Entry<ObjectIdentifier, PropertyReference> e : chunk) {
                if (current != null && !current.equals(e.getKey())) {
                    specs.add(new ReadAccessSpecification(current, props));
                    props = new ArrayList<>();
                }
                current = e.getKey();
                props.add(e.getValue());
            }
            specs.add(new ReadAccessSpecification(current, props));
            context.trace("read " + chunk.size() + " properties of device " + device.instance());
            out.addAll(session.await(session.client().readBatch(device, specs)));
        }
        return out;
    }

    /**
     * The properties of one object, and how they were read.
     *
     * @param method {@code all} (ReadPropertyMultiple ALL), {@code property-list} (each property of Property_List) or
     *        {@code common} (the properties of every object, without those that the object does not have)
     * @param results the results
     */
    record AllProperties(String method, List<PropertyResult> results) {
    }

    /**
     * Reads every property of an object: ReadPropertyMultiple ALL; when the device refuses it, each property of
     * Property_List; without Property_List, the properties of every object.
     *
     * @param context the run
     * @param device the device
     * @param o the object
     * @return the properties
     */
    static AllProperties all(Context context, DeviceIdentifier device, ObjectIdentifier o)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        try {
            context.trace("ReadPropertyMultiple " + Values.object(o) + " all");
            return new AllProperties("all", session.await(session.client().readPropertyMultiple(device,
                    List.of(ReadAccessSpecification.of(o, PropertyIdentifier.ALL)))));
        } catch (BACnetErrorException | BACnetRejectException | BACnetAbortException e) {
            context.trace("no ALL: " + e.getMessage());
        }
        Set<PropertyIdentifier> list = new LinkedHashSet<>(List.of(PropertyIdentifier.OBJECT_IDENTIFIER,
                PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.OBJECT_TYPE));
        String method;
        try {
            BACnetValue pl = session.await(session.client().readProperty(device, o, PropertyIdentifier.PROPERTY_LIST));
            method = "property-list";
            for (BACnetValue v : Values.elements(pl)) {
                if (v instanceof BACnetValue.Enumerated e) {
                    list.add(PropertyIdentifier.of(e.value()));
                }
            }
            list.add(PropertyIdentifier.PROPERTY_LIST);
        } catch (BACnetErrorException | BACnetRejectException | BACnetAbortException e) {
            method = "common";
            list.addAll(PropsCommand.COMMON);
        }
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        for (PropertyIdentifier p : list) {
            refs.add(ref(o, p));
        }
        List<PropertyResult> results = batch(context, device, refs);
        if (method.equals("common")) {
            results = results.stream().filter(r -> r.error().map(e -> !e.errorCode().name()
                    .equals("unknown-property")).orElse(true)).toList();
        }
        return new AllProperties(method, results);
    }

    /** One pair of an object and a property, for {@link #batch}. */
    static Map.Entry<ObjectIdentifier, PropertyReference> ref(ObjectIdentifier o, PropertyIdentifier p) {
        return Map.entry(o, PropertyReference.of(p));
    }

    /** The JSON form of an error of the device: its class and its code, by their names. */
    static Map<String, Object> error(BACnetError e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("class", e.errorClass().name());
        m.put("code", e.errorCode().name());
        return m;
    }

    /** An error of the device as text: {@code class:code}. */
    static String errorText(BACnetError e) {
        return e.errorClass().name() + ":" + e.errorCode().name();
    }

    /** The JSON form of one result: object, property, index, value, error. */
    static Map<String, Object> result(PropertyResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("object", Values.object(r.object()));
        m.put("property", r.reference().property().name());
        m.put("index", r.reference().arrayIndex().isPresent() ? r.reference().arrayIndex().getAsLong() : null);
        m.put("value", r.value().map(Values::json).orElse(null));
        m.put("error", r.error().map(Reads::error).orElse(null));
        return m;
    }

    /** The name of the property of a result, with its index: {@code priority-array[8]}. */
    static String property(PropertyReference ref) {
        return ref.property().name() + (ref.arrayIndex().isPresent() ? "[" + ref.arrayIndex().getAsLong() + "]" : "");
    }

    /**
     * The exit code of a read of several points: 0 when each succeeded, 6 when some failed, and the code of a device
     * error when all failed.
     */
    static ExitCode exit(List<PropertyResult> results) {
        long failed = results.stream().filter(r -> !r.isSuccess()).count();
        if (failed == 0) {
            return ExitCode.SUCCESS;
        }
        return failed == results.size() ? ExitCode.DEVICE_ERROR : ExitCode.PARTIAL;
    }

    /**
     * Reads what a table needs to name the values of some objects: units, state texts, active and inactive texts.
     * A failure gives no labels: they are a help only.
     *
     * @param context the run
     * @param device the device
     * @param objects the objects
     * @return the labels of each object that has some
     */
    static Map<ObjectIdentifier, Values.Labels> labels(Context context, DeviceIdentifier device,
            Collection<ObjectIdentifier> objects) throws InterruptedException {
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        for (ObjectIdentifier o : new LinkedHashSet<>(objects)) {
            if (Values.analog(o.type())) {
                refs.add(ref(o, PropertyIdentifier.UNITS));
            } else if (Values.multiState(o.type())) {
                refs.add(ref(o, PropertyIdentifier.STATE_TEXT));
            } else if (Values.binary(o.type())) {
                refs.add(ref(o, PropertyIdentifier.INACTIVE_TEXT));
                refs.add(ref(o, PropertyIdentifier.ACTIVE_TEXT));
            }
        }
        Map<ObjectIdentifier, Values.Labels> out = new LinkedHashMap<>();
        if (refs.isEmpty()) {
            return out;
        }
        List<PropertyResult> results;
        try {
            results = batch(context, device, refs);
        } catch (BACnetException e) {
            context.trace("no labels: " + e.getMessage());
            return out;
        }
        for (PropertyResult r : results) {
            if (r.value().isEmpty()) {
                continue;
            }
            Values.Labels l = out.getOrDefault(r.object(), Values.Labels.NONE);
            BACnetValue v = r.value().get();
            String p = r.reference().property().name();
            if (p.equals("units") && v instanceof BACnetValue.Enumerated e && e.value() <= Integer.MAX_VALUE) {
                l = new Values.Labels(OptionalInt.of((int) e.value()), l.stateTexts(), l.inactiveText(),
                        l.activeText());
            } else if (p.equals("state-text")) {
                List<String> texts = new ArrayList<>();
                for (BACnetValue t : Values.elements(v)) {
                    texts.add(t instanceof BACnetValue.CharacterString c ? c.text() : Values.plain(t));
                }
                l = new Values.Labels(l.units(), texts, l.inactiveText(), l.activeText());
            } else if (p.equals("inactive-text") && v instanceof BACnetValue.CharacterString c) {
                l = new Values.Labels(l.units(), l.stateTexts(), Optional.of(c.text()), l.activeText());
            } else if (p.equals("active-text") && v instanceof BACnetValue.CharacterString c) {
                l = new Values.Labels(l.units(), l.stateTexts(), l.inactiveText(), Optional.of(c.text()));
            }
            out.put(r.object(), l);
        }
        return out;
    }
}
