package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet who-am-i}: asks for a device identity, after the safety rules. */
@Command(name = "who-am-i", description = "Ask every device for the identity of a device that has none yet (Who-Am-I), "
        + "with its vendor, model and serial number. A supervisor can answer with You-Are: see it with 'bacnet listen "
        + "--messages'. Use it to test a supervisor. Asks for confirmation; --dry-run shows the request and sends "
        + "nothing. The request goes to the audit trail.")
public final class WhoAmICommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/who-am-i/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Option(names = "--vendor", paramLabel = "N", required = true,
            description = "The vendor identifier of the device, 0 to 65535.")
    private Long vendor;

    @Option(names = "--model", paramLabel = "TEXT", required = true, description = "The model name of the device.")
    private String model;

    @Option(names = "--serial", paramLabel = "TEXT", required = true, description = "The serial number of the device.")
    private String serial;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public WhoAmICommand(Context context) {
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

    /** Checks the fields that name a device before it has an instance. */
    static void check(Long vendor, String model, String serial) {
        Numbers.check(vendor, "--vendor", 0, 65_535);
        for (Map.Entry<String, String> e : Map.of("--model", model, "--serial", serial).entrySet()) {
            if (e.getValue().isEmpty() || e.getValue().length() > 256) {
                throw new CliException(ExitCode.USAGE, e.getKey() + ": 1 to 256 characters");
            }
        }
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "who-am-i");
        gate.checkAllowed();
        OutputFormat format = context.format("who-am-i", OUTPUTS);
        check(vendor, model, serial);
        WhoAmIRequest request = new WhoAmIRequest(vendor, BACnetValue.CharacterString.of(model),
                BACnetValue.CharacterString.of(serial));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("vendor", vendor);
        fields.put("model", model);
        fields.put("serial", serial);
        Announcement a = new Announcement(Announcement.EVERY_DEVICE, Optional.empty(), "who-am-i", fields,
                "ask every device for the identity of the device of vendor " + vendor + ", model '" + model
                        + "', serial number '" + serial + "'");
        Session session = context.session();
        SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(session.client()
                .broadcastWhoAmI(request)));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
