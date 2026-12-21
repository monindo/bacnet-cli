package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

/** {@code bacnet props}: every property of an object. */
@Command(name = "props", description = "Read every property of an object: ReadPropertyMultiple of ALL; if the device "
        + "refuses it, each property of its Property_List; without Property_List, the common properties.")
public final class PropsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/props/1";

    /** The properties that the last fallback asks for, when the object has no Property_List. */
    static final List<PropertyIdentifier> COMMON = List.of(PropertyIdentifier.OBJECT_IDENTIFIER,
            PropertyIdentifier.OBJECT_NAME, PropertyIdentifier.OBJECT_TYPE, PropertyIdentifier.PRESENT_VALUE,
            PropertyIdentifier.DESCRIPTION, PropertyIdentifier.STATUS_FLAGS, PropertyIdentifier.EVENT_STATE,
            PropertyIdentifier.RELIABILITY, PropertyIdentifier.OUT_OF_SERVICE, PropertyIdentifier.UNITS,
            PropertyIdentifier.PRIORITY_ARRAY, PropertyIdentifier.RELINQUISH_DEFAULT,
            PropertyIdentifier.CURRENT_COMMAND_PRIORITY, PropertyIdentifier.NUMBER_OF_STATES,
            PropertyIdentifier.STATE_TEXT, PropertyIdentifier.ACTIVE_TEXT, PropertyIdentifier.INACTIVE_TEXT,
            PropertyIdentifier.POLARITY, PropertyIdentifier.MIN_PRES_VALUE, PropertyIdentifier.MAX_PRES_VALUE,
            PropertyIdentifier.COV_INCREMENT, PropertyIdentifier.RESOLUTION, PropertyIdentifier.DEVICE_TYPE);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT", description = "The object: analog-input,1, ai:1, AI1 or its name.")
    private String object;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public PropsCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return SCHEMA;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("props", OUTPUTS);
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
        Reads.AllProperties all = Reads.all(context, dev, o);
        String method = all.method();
        List<PropertyResult> results = all.results();
        write(format, dev, o, method, results);
        return results.stream().anyMatch(PropertyResult::isSuccess) ? ExitCode.SUCCESS.code()
                : ExitCode.DEVICE_ERROR.code();
    }

    private void write(OutputFormat format, DeviceIdentifier dev, ObjectIdentifier o, String method,
            List<PropertyResult> results) throws InterruptedException {
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("object", Values.object(o));
            doc.put("method", method);
            Values.Labels labels = labels(results);
            doc.put("results", results.stream().map(r -> {
                Map<String, Object> m = Reads.result(r);
                m.put("text", r.value().map(v -> Values.display(o.type(), r.reference().property(), v, labels))
                        .orElse(null));
                return m;
            }).toList());
            context.println(Json.write(doc, true));
            return;
        }
        Values.Labels labels = labels(results);
        Table t = new Table("PROPERTY", "VALUE");
        for (PropertyResult r : results) {
            t.row(Reads.property(r.reference()), r.value().map(v -> Values.display(o.type(), r.reference().property(),
                    v, labels)).orElseGet(() -> "error " + Reads.errorText(r.error().orElseThrow())));
        }
        context.print(t.render());
    }

    /** The labels of the object, from the properties that were read. */
    private static Values.Labels labels(List<PropertyResult> results) {
        OptionalInt units = OptionalInt.empty();
        List<String> states = List.of();
        Optional<String> inactive = Optional.empty();
        Optional<String> active = Optional.empty();
        for (PropertyResult r : results) {
            if (r.value().isEmpty()) {
                continue;
            }
            BACnetValue v = r.value().get();
            switch (r.reference().property().name()) {
                case "units" -> {
                    if (v instanceof BACnetValue.Enumerated e && e.value() <= Integer.MAX_VALUE) {
                        units = OptionalInt.of((int) e.value());
                    }
                }
                case "state-text" -> {
                    states = Values.elements(v).stream().map(s -> s instanceof BACnetValue.CharacterString c
                            ? c.text() : Values.plain(s)).toList();
                }
                case "inactive-text" -> {
                    if (v instanceof BACnetValue.CharacterString c) {
                        inactive = Optional.of(c.text());
                    }
                }
                case "active-text" -> {
                    if (v instanceof BACnetValue.CharacterString c) {
                        active = Optional.of(c.text());
                    }
                }
                default -> {
                    // no label
                }
            }
        }
        return new Values.Labels(units, states, inactive, active);
    }
}
