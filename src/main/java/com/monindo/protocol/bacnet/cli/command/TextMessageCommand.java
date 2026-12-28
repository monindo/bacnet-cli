package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.TextMessageClass;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet text-message}: a text message to a device, after the safety rules. */
@Command(name = "text-message", description = "Send a text message to a device (ConfirmedTextMessage or "
        + "UnconfirmedTextMessage). The device shows or handles the text in its own way. Asks for confirmation; "
        + "--dry-run shows the request and sends nothing. The request goes to the audit trail.")
public final class TextMessageCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/text-message/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    /** The most characters of a message. */
    private static final int MAX_MESSAGE = 1024;

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "TEXT", description = "The message, 1 to 1024 characters.")
    private String message;

    @Option(names = "--class", paramLabel = "CLASS",
            description = "The class of the message: a number, or a text of 1 to 64 characters. Default: none.")
    private String messageClass;

    @Option(names = "--urgent", description = "Send the message with the priority urgent. Default: normal.")
    private boolean urgent;

    @Option(names = "--source-device", paramLabel = "N",
            description = "The device instance that the message gives as its source, 0 to 4194303. Default: 4194303, "
                    + "no instance.")
    private Long source;

    @Option(names = "--unconfirmed", description = "Send the unconfirmed service: the device does not answer.")
    private boolean unconfirmed;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public TextMessageCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "text-message");
        gate.checkAllowed();
        OutputFormat format = context.format("text-message", OUTPUTS);
        if (message.isEmpty() || message.length() > MAX_MESSAGE) {
            throw new CliException(ExitCode.USAGE, "TEXT: 1 to " + MAX_MESSAGE + " characters");
        }
        Numbers.check(source, "--source-device", 0, ObjectIdentifier.WILDCARD_INSTANCE);
        Optional<TextMessageClass> kind = Optional.empty();
        if (messageClass != null && messageClass.matches("[0-9]+")) {
            kind = Optional.of(new TextMessageClass.OfNumeric(Numbers.of(messageClass, "--class", 0, 0xFFFF_FFFFL)));
        } else if (messageClass != null) {
            if (messageClass.isEmpty() || messageClass.length() > 64) {
                throw new CliException(ExitCode.USAGE, "--class: a number, or 1 to 64 characters");
            }
            kind = Optional.of(new TextMessageClass.OfCharacter(BACnetValue.CharacterString.of(messageClass)));
        }
        long from = source == null ? ObjectIdentifier.WILDCARD_INSTANCE : source;
        TextMessage request = new TextMessage(ObjectIdentifier.of(ObjectType.DEVICE, (int) from), kind, urgent ? 1 : 0,
                BACnetValue.CharacterString.of(message));
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("message", message);
        fields.put("class", messageClass);
        fields.put("priority", urgent ? "urgent" : "normal");
        fields.put("sourceDevice", from);
        fields.put("confirmed", !unconfirmed);
        Action a = new Action(dev, Changes.address(context, dev), unconfirmed ? "unconfirmed-text-message"
                : "confirmed-text-message", Optional.empty(), fields, "send the " + (urgent ? "urgent " : "")
                + "message '" + message + "'");
        SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(unconfirmed
                ? session.client().sendTextMessage(dev, request) : session.client().textMessage(dev, request)));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
