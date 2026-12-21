package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet relinquish}: releases the command at one priority. */
@Command(name = "relinquish", description = "Release the command of an object at one priority: write null to its "
        + "present-value there. The next slot with a value, or the relinquish default, takes control. Asks for "
        + "confirmation; each request goes to the audit trail.")
public final class RelinquishCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/relinquish/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT",
            description = "The commandable object: analog-output,1, ao:1, AO1 or its name.")
    private String object;

    @Option(names = "--priority", paramLabel = "N",
            description = "The priority to release, 1 to 16. Needed, unless the site has a default priority.")
    private Integer priority;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public RelinquishCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "relinquish");
        gate.checkAllowed();
        OutputFormat format = context.format("relinquish", OUTPUTS);
        Priority prio = Changes.priority(context, priority).orElseThrow(() -> new CliException(ExitCode.USAGE,
                "give --priority 1 to 16, the priority to release. Nothing was sent."));
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
        List<PropertyResult> slot = Reads.batch(context, dev, List.of(Map.entry(o,
                PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, prio.level()))));
        Optional<BACnetValue> before = slot.get(0).value();
        if (slot.get(0).error().isPresent()) {
            throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " of device " + dev.instance()
                    + " has no priority array: it is not commandable (" + Reads.errorText(slot.get(0).error().get())
                    + "). Nothing was sent.");
        }
        if (before.filter(BACnetValue.Null.class::isInstance).isPresent()) {
            context.note("note: priority " + prio.level() + " of " + Values.object(o) + " is already empty");
        }
        Change change = new Change(dev, Changes.address(context, dev), o,
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), Optional.of(prio), before,
                BACnetValue.Null.INSTANCE);
        SafetyGate.Result result = gate.apply(List.of(change), c -> {
            context.trace("WriteProperty " + SafetyGate.describe(c));
            session.await(session.client().relinquish(c.device(), c.object(), PropertyIdentifier.PRESENT_VALUE,
                    c.priority().orElseThrow()));
        });
        Changes.write(context, format, SCHEMA, List.of(change), result);
        return ExitCode.SUCCESS.code();
    }
}
