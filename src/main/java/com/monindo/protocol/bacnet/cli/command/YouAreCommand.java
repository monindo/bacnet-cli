package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet you-are}: gives a device its identity, after the safety rules. */
@Command(name = "you-are", description = "Give a device instance, a MAC address or both to the device with a vendor, a "
        + "model and a serial number (You-Are). The request goes to every device; only the one that it names uses it. "
        + "A new device asks for it with Who-Am-I: see it with 'bacnet listen --messages'. Asks for confirmation; "
        + "--dry-run shows the request and sends nothing. The request goes to the audit trail.")
public final class YouAreCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/you-are/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Option(names = "--vendor", paramLabel = "N", required = true,
            description = "The vendor identifier of the device, 0 to 65535.")
    private Long vendor;

    @Option(names = "--model", paramLabel = "TEXT", required = true, description = "The model name of the device.")
    private String model;

    @Option(names = "--serial", paramLabel = "TEXT", required = true, description = "The serial number of the device.")
    private String serial;

    @Option(names = "--instance", paramLabel = "N",
            description = "The device instance to give, 0 to 4194302. It must be free on the whole BACnet network.")
    private Long instance;

    @Option(names = "--mac", paramLabel = "HEX",
            description = "The MAC address to give, 1 to 6 octets in hexadecimal, such as 0a.")
    private String mac;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public YouAreCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "you-are");
        gate.checkAllowed();
        OutputFormat format = context.format("you-are", OUTPUTS);
        WhoAmICommand.check(vendor, model, serial);
        if (instance == null && mac == null) {
            throw new CliException(ExitCode.USAGE, "give --instance, --mac or both");
        }
        Numbers.check(instance, "--instance", 0, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        if (mac != null && !mac.matches("([0-9A-Fa-f]{2}){1,6}")) {
            throw new CliException(ExitCode.USAGE, "--mac: 1 to 6 octets in hexadecimal, such as 0a");
        }
        YouAreRequest request = new YouAreRequest(vendor, BACnetValue.CharacterString.of(model),
                BACnetValue.CharacterString.of(serial),
                Optional.ofNullable(instance).map(n -> ObjectIdentifier.of(ObjectType.DEVICE, n.intValue())),
                Optional.ofNullable(mac).map(m -> new BACnetValue.OctetString(HexFormat.of().parseHex(m))));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("vendor", vendor);
        fields.put("model", model);
        fields.put("serial", serial);
        fields.put("instance", instance);
        fields.put("mac", mac == null ? null : Ascii.lower(mac));
        String given = (instance == null ? "" : "device instance " + instance) + (instance != null && mac != null
                ? " and " : "") + (mac == null ? "" : "MAC address " + Ascii.lower(mac));
        Announcement a = new Announcement(Announcement.EVERY_DEVICE, Optional.empty(), "you-are", fields,
                "give " + given + " to the device of vendor " + vendor + ", model '" + model + "', serial number '"
                        + serial + "'");
        Session session = context.session();
        SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(session.client()
                .broadcastYouAre(request)));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
