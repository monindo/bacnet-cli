package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonFormatException;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet private-transfer}: a service of a vendor, after the safety rules. */
@Command(name = "private-transfer", description = "Call a service of a vendor in a device (ConfirmedPrivateTransfer or "
        + "UnconfirmedPrivateTransfer), and show the result block of the device. Only the documentation of the vendor "
        + "says what the service does: treat each one as a change. Asks for confirmation; --dry-run shows the request "
        + "and sends nothing. The request goes to the audit trail.")
public final class PrivateTransferCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/private-transfer/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "VENDOR", description = "The vendor identifier of the service, 0 to 65535.")
    private String vendor;

    @Parameters(index = "2", paramLabel = "SERVICE", description = "The number of the service, 0 to 4294967295.")
    private String service;

    @Option(names = "--params", paramLabel = "JSON",
            description = "The parameters of the service, in the JSON form of a value.")
    private String params;

    @Option(names = "--unconfirmed", description = "Send the unconfirmed service: the device does not answer.")
    private boolean unconfirmed;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public PrivateTransferCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "private-transfer");
        gate.checkAllowed();
        OutputFormat format = context.format("private-transfer", OUTPUTS);
        long vendorId = Numbers.of(vendor, "VENDOR", 0, 65_535);
        long number = Numbers.of(service, "SERVICE", 0, 0xFFFF_FFFFL);
        Optional<BACnetValue> parameters = Optional.empty();
        if (params != null) {
            try {
                parameters = Optional.of(BACnetJson.readValue(params, ValueParser.JSON_LIMITS));
            } catch (JsonFormatException e) {
                throw new CliException(ExitCode.USAGE, "--params: not the JSON form of a value: "
                        + Text.oneLine(e.getMessage()));
            }
        }
        PrivateTransfer request = new PrivateTransfer(vendorId, number, parameters);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("vendor", vendorId);
        fields.put("service", number);
        fields.put("parameters", parameters.map(Values::json).orElse(null));
        fields.put("confirmed", !unconfirmed);
        Action a = new Action(dev, Changes.address(context, dev), unconfirmed ? "unconfirmed-private-transfer"
                : "confirmed-private-transfer", Optional.empty(), fields, "call service " + number + " of vendor "
                + vendorId + (parameters.isPresent() ? " with parameters" : ""));
        PrivateTransfer[] answer = new PrivateTransfer[1];
        SafetyGate.Result result = gate.apply(List.of(a), x -> {
            if (unconfirmed) {
                session.await(session.client().sendPrivateTransfer(dev, request));
            } else {
                answer[0] = session.await(session.client().privateTransfer(dev, request));
            }
        });
        Optional<BACnetValue> block = Optional.ofNullable(answer[0]).flatMap(PrivateTransfer::parameters);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("result", block.map(Values::json).orElse(null));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, extra);
        if (format != OutputFormat.JSON && answer[0] != null) {
            context.println("result: " + block.map(Values::plain).map(Text::escape).orElse("none"));
        }
        return ExitCode.SUCCESS.code();
    }
}
