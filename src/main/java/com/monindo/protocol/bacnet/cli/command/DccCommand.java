package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet dcc}: DeviceCommunicationControl, after the safety rules. */
@Command(name = "dcc", description = "Enable or disable the communication of a device "
        + "(DeviceCommunicationControl). A disabled device answers only this service and ReinitializeDevice. The "
        + "password comes from the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt, never "
        + "from the command line. Asks for confirmation; --dry-run shows the request and sends nothing. The request "
        + "goes to the audit trail, never the password.")
public final class DccCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/dcc/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final List<String> STATES = List.of("enable", "disable", "disable-initiation");

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "STATE", description = "enable, disable or disable-initiation.")
    private String state;

    @Option(names = "--duration", paramLabel = "MINUTES",
            description = "How long the state lasts, 1 to 65535 minutes; then the device enables itself. Default: no "
                    + "limit.")
    private Integer duration;

    @Option(names = "--instance", paramLabel = "N",
            description = "The instance of the device at the address DEVICE, 0 to 4194302: the command then asks the "
                    + "device nothing before the request. A device whose communication is disabled needs it.")
    private Integer instance;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public DccCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "dcc");
        gate.checkAllowed();
        OutputFormat format = context.format("dcc", OUTPUTS);
        int index = STATES.indexOf(Ascii.lower(state));
        if (index < 0) {
            throw new CliException(ExitCode.USAGE, "STATE: expected enable, disable or disable-initiation");
        }
        CommunicationState cs = switch (index) {
            case 0 -> CommunicationState.ENABLED;
            case 1 -> CommunicationState.DISABLED;
            default -> CommunicationState.INITIATION_DISABLED;
        };
        if (duration != null && (duration < 1 || duration > 65_535)) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1 to 65535 minutes");
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolveSilent(device, remote.remote(), instance).device();
        Optional<SecretReference> ref = Passwords.reference(context, device, dev);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("state", STATES.get(index));
        fields.put("durationMinutes", duration);
        fields.put("password", Passwords.source(ref));
        Action dcc = new Action(dev, Changes.address(context, dev), "device-communication-control", Optional.empty(),
                fields, "communication control: " + STATES.get(index)
                        + (duration == null ? "" : " for " + duration + " minutes"));
        SafetyGate.Result result = gate.apply(List.of(dcc), a -> {
            char[] password = Passwords.read(context, ref, dev);
            try {
                context.trace("DeviceCommunicationControl " + SafetyGate.describe(a));
                session.await(session.client().deviceCommunicationControl(dev, cs,
                        duration == null ? null : Duration.ofMinutes(duration), password));
            } finally {
                if (password != null) {
                    Arrays.fill(password, '\0');
                }
            }
        });
        Changes.writeActions(context, format, SCHEMA, List.of(dcc), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
