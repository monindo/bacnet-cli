package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet life-safety}: LifeSafetyOperation, after the safety rules. */
@Command(name = "life-safety", description = "Silence or reset life safety objects of a device (LifeSafetyOperation): "
        + "one object, or every object that the operation applies to. Such a device protects people: do this only when "
        + "the person who is responsible for it asked for it. Asks for confirmation; --dry-run shows the request and "
        + "sends nothing. The request goes to the audit trail.")
public final class LifeSafetyCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/life-safety/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final int MAX_SOURCE = 64;

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OPERATION",
            description = "silence, silence-audible, silence-visual, unsilence, unsilence-audible, unsilence-visual, "
                    + "reset, reset-alarm, reset-fault, or a number.")
    private String operation;

    @Parameters(index = "2", arity = "0..1", paramLabel = "OBJECT",
            description = "The object: life-safety-zone,1, lsz:1 or its name. Default: every object that the "
                    + "operation applies to.")
    private String object;

    @Option(names = "--source", paramLabel = "TEXT",
            description = "Who asks: the name of an operator or a process, 1 to 64 characters. Default: bacnet-cli.")
    private String source = "bacnet-cli";

    @Option(names = "--process-id", paramLabel = "N",
            description = "The identifier of the process that asks, 0 to 4294967295. Default: 0.")
    private Long processId = 0L;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public LifeSafetyCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "life-safety");
        gate.checkAllowed();
        OutputFormat format = context.format("life-safety", OUTPUTS);
        String name = Ascii.lower(operation.strip());
        long code = name.matches("[0-9]{1,5}") ? Numbers.of(name, "OPERATION", 1, 65_535)
                : Names.value(Names.Kind.LIFE_SAFETY_OPERATION, name).filter(n -> n != 0)
                .orElseThrow(() -> new CliException(ExitCode.USAGE, "OPERATION: '" + Text.escape(operation)
                        + "' is not an operation: give silence, unsilence, reset or one of their forms, or a number"));
        if (source.isEmpty() || source.length() > MAX_SOURCE) {
            throw new CliException(ExitCode.USAGE, "--source: 1 to " + MAX_SOURCE + " characters");
        }
        Numbers.check(processId, "--process-id", 0, 0xFFFF_FFFFL);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Optional<ObjectIdentifier> target = Optional.empty();
        if (object != null) {
            target = Optional.of(new ObjectResolver(context).resolve(dev, object, true));
        }
        LifeSafetyOperationRequest request = new LifeSafetyOperationRequest(processId,
                BACnetValue.CharacterString.of(source), code, target);
        String shown = Names.of(Names.Kind.LIFE_SAFETY_OPERATION, code).orElse("operation " + code);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("operation", shown);
        fields.put("source", source);
        fields.put("processId", processId);
        Action a = new Action(dev, Changes.address(context, dev), "life-safety-operation", target, fields,
                "life safety: " + shown + " " + target.map(Values::object).orElse("every object"));
        SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(session.client()
                .lifeSafetyOperation(dev, request)));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
