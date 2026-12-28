package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ReinitializedState;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet reinit}: ReinitializeDevice, after the safety rules. */
@Command(name = "reinit", description = "Restart a device, or move it through the states of backup and restore "
        + "(ReinitializeDevice). The password comes from the site profile, the environment variable "
        + "BACNET_DEVICE_PASSWORD or a prompt, never from the command line. Asks for confirmation; --dry-run shows the "
        + "request and sends nothing. The request goes to the audit trail, never the password. Use 'bacnet backup' "
        + "and 'bacnet restore' for the whole procedures.")
public final class ReinitCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/reinit/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "STATE",
            description = "coldstart, warmstart, activate-changes, start-backup, end-backup, start-restore, "
                    + "end-restore or abort-restore.")
    private String state;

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
    public ReinitCommand(Context context) {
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

    /** The name of a state, in lower case with hyphens. */
    static String name(ReinitializedState s) {
        return Ascii.lower(s.name()).replace('_', '-');
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "reinit");
        gate.checkAllowed();
        OutputFormat format = context.format("reinit", OUTPUTS);
        ReinitializedState rs = Arrays.stream(ReinitializedState.values())
                .filter(s -> name(s).equals(Ascii.lower(state))).findFirst()
                .orElseThrow(() -> new CliException(ExitCode.USAGE, "STATE: expected coldstart, warmstart, "
                        + "activate-changes, start-backup, end-backup, start-restore, end-restore or abort-restore"));
        DeviceIdentifier dev = new Devices(context).resolveSilent(device, remote.remote(), instance).device();
        Optional<SecretReference> ref = Passwords.reference(context, device, dev);
        Action action = request(context, dev, rs, ref);
        SafetyGate.Result result = gate.apply(List.of(action), a -> send(context, dev, rs, () -> Passwords.read(context, ref, dev)));
        Changes.writeActions(context, format, SCHEMA, List.of(action), result, Map.of());
        return ExitCode.SUCCESS.code();
    }

    /** The action of a ReinitializeDevice request. */
    static Action request(Context context, DeviceIdentifier dev, ReinitializedState rs,
            Optional<SecretReference> password) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("state", name(rs));
        fields.put("password", Passwords.source(password));
        return new Action(dev, Changes.address(context, dev), "reinitialize-device", Optional.empty(), fields,
                "reinitialize: " + name(rs));
    }

    /** Sends a ReinitializeDevice request, and clears the password after it. */
    static void send(Context context, DeviceIdentifier dev, ReinitializedState rs, Passwords.Source source)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        char[] password = source.read();
        try {
            context.trace("ReinitializeDevice " + name(rs) + " to device " + dev.instance());
            session.await(session.client().reinitializeDevice(dev, rs, password));
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }
}
