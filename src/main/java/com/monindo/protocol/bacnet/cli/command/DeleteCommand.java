package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

/** {@code bacnet delete}: DeleteObject, after the safety rules. */
@Command(name = "delete", description = "Delete an object of a device (DeleteObject). Asks for confirmation; "
        + "--dry-run shows the request and sends nothing. The request goes to the audit trail. 'bacnet undo' cannot "
        + "bring the object back.")
public final class DeleteCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/delete/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT", description = "The object: analog-value,10, av:10 or its name.")
    private String object;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public DeleteCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "delete");
        gate.checkAllowed();
        OutputFormat format = context.format("delete", OUTPUTS);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
        List<PropertyResult> r = Reads.batch(context, dev, List.of(Reads.ref(o, PropertyIdentifier.OBJECT_NAME)));
        Optional<String> objectName = r.get(0).value().filter(v -> v instanceof BACnetValue.CharacterString)
                .map(v -> ((BACnetValue.CharacterString) v).text());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("objectName", objectName.orElse(null));
        Action delete = new Action(dev, Changes.address(context, dev), "delete-object", Optional.of(o), fields,
                "delete " + Values.object(o) + objectName.map(n -> " (" + n + ")").orElse(""));
        SafetyGate.Result result = gate.apply(List.of(delete), a -> {
            context.trace("DeleteObject " + SafetyGate.describe(a));
            session.await(session.client().deleteObject(dev, o));
        });
        Changes.writeActions(context, format, SCHEMA, List.of(delete), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
