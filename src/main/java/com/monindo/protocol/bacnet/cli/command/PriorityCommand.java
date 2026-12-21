package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

/** {@code bacnet priority}: the priority array of a commandable object, and the slot in control. */
@Command(name = "priority", description = "Show the 16 slots of the priority array of a commandable object, the "
        + "relinquish default, and the slot in control.")
public final class PriorityCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/priority/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT",
            description = "The commandable object: analog-output,1, ao:1, AO1 or its name.")
    private String object;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public PriorityCommand(Context context) {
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
        OutputFormat format = context.format("priority", OUTPUTS);
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
        List<PropertyResult> r = Reads.batch(context, dev, List.of(
                Reads.ref(o, PropertyIdentifier.PRIORITY_ARRAY),
                Reads.ref(o, PropertyIdentifier.RELINQUISH_DEFAULT),
                Reads.ref(o, PropertyIdentifier.CURRENT_COMMAND_PRIORITY)));
        if (r.get(0).value().isEmpty() || !(r.get(0).value().get() instanceof BACnetValue.ValueList slots)
                || slots.values().size() != 16) {
            throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " of device " + dev.instance()
                    + " has no priority array of 16 slots: it is not commandable"
                    + r.get(0).error().map(e -> " (" + Reads.errorText(e) + ")").orElse(""));
        }
        OptionalInt inControl = OptionalInt.empty();
        for (int i = 0; i < 16; i++) {
            if (!(slots.values().get(i) instanceof BACnetValue.Null)) {
                inControl = OptionalInt.of(i + 1);
                break;
            }
        }
        Optional<BACnetValue> relinquishDefault = r.get(1).value();
        OptionalInt current = OptionalInt.empty();
        if (r.get(2).value().isPresent() && r.get(2).value().get() instanceof BACnetValue.Unsigned u
                && u.value() >= 1 && u.value() <= 16) {
            current = OptionalInt.of((int) u.value());
        }
        if (r.get(2).value().isPresent() && !current.equals(inControl)) {
            context.note("note: Current_Command_Priority of the device does not match the first slot with a value");
        }
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("priority", i + 1);
                BACnetValue v = slots.values().get(i);
                m.put("value", v instanceof BACnetValue.Null ? null : Values.json(v));
                list.add(m);
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("object", Values.object(o));
            doc.put("slots", list);
            doc.put("relinquishDefault", relinquishDefault.map(Values::json).orElse(null));
            doc.put("currentCommandPriority", current.isPresent() ? current.getAsInt() : null);
            doc.put("inControl", inControl.isPresent() ? inControl.getAsInt() : null);
            context.println(Json.write(doc, true));
            return ExitCode.SUCCESS.code();
        }
        Values.Labels labels = Reads.labels(context, dev, List.of(o)).getOrDefault(o, Values.Labels.NONE);
        Table t = new Table("PRIORITY", "VALUE", "");
        for (int i = 0; i < 16; i++) {
            BACnetValue v = slots.values().get(i);
            t.row(i + 1, v instanceof BACnetValue.Null ? "" : Values.display(o.type(),
                    PropertyIdentifier.PRESENT_VALUE, v, labels), inControl.isPresent() && inControl.getAsInt() == i + 1
                    ? "<- in control" : "");
        }
        t.row("default", relinquishDefault.map(v -> Values.display(o.type(), PropertyIdentifier.RELINQUISH_DEFAULT,
                v, labels)).orElse(""), inControl.isEmpty() ? "<- in control" : "");
        context.print(t.render());
        return ExitCode.SUCCESS.code();
    }
}
