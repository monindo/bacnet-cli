package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.TypedValues;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.GroupChannelValue;
import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet write-group}: WriteGroup, after the safety rules. */
@Command(name = "write-group", description = "Write values to the channels of a control group (WriteGroup), in one "
        + "device or in every device. The Channel objects of the group pass the values on to their members. Devices "
        + "do not answer this service: read a member to see the result. Asks for confirmation; --dry-run shows the "
        + "request and sends nothing. The request goes to the audit trail.")
public final class WriteGroupCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/write-group/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    /** The most channels of one request. */
    private static final int MAX_CHANNELS = 128;

    @Parameters(index = "0", paramLabel = "GROUP", description = "The number of the control group, 1 to 4294967295.")
    private String group;

    @Parameters(index = "1..*", arity = "1..*", paramLabel = "CHANNEL=VALUE[@PRIORITY]",
            description = "The value of a channel, at most 128. The value is a number (a REAL), active, inactive, "
                    + "true, false, null, or TYPE:VALUE with the type real, double, unsigned, integer, enumerated or "
                    + "text. A priority after @ takes the place of --priority for this channel.")
    private List<String> channels = new ArrayList<>();

    @Option(names = "--to", paramLabel = "DEVICE",
            description = "Send the request to one device: an instance (1001), @Name, an alias of the site, or an "
                    + "address.")
    private String device;

    @Option(names = "--everyone", description = "Send the request to every device, on all networks.")
    private boolean everyone;

    @Option(names = "--priority", paramLabel = "N",
            description = "The write priority, 1 (highest) to 16. Needed, unless the site has a default priority.")
    private Integer priority;

    @Option(names = "--inhibit-delay", description = "Ask the Channel objects to write without their execution delays.")
    private boolean inhibitDelay;

    @Option(names = "--layout", paramLabel = "LAYOUT",
            description = "The layout of the request: standard, priority-first-tagged-value or "
                    + "priority-first-untagged-value. Use another layout than standard only for a device that does not "
                    + "read it. Default: standard.")
    private String layout = "standard";

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public WriteGroupCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "write-group");
        gate.checkAllowed();
        OutputFormat format = context.format("write-group", OUTPUTS);
        if (everyone == (device != null)) {
            throw new CliException(ExitCode.USAGE, "give --to DEVICE or --everyone");
        }
        long number = Numbers.of(group, "GROUP", 1, 0xFFFF_FFFFL);
        WriteGroupLayout form = layout(layout);
        Priority level = Changes.priority(context, priority).orElseThrow(() -> new CliException(ExitCode.USAGE,
                "--priority: give the write priority, 1 to 16"));
        if (channels.size() > MAX_CHANNELS) {
            throw new CliException(ExitCode.USAGE, "at most " + MAX_CHANNELS + " channels");
        }
        List<GroupChannelValue> values = new ArrayList<>();
        List<Object> shown = new ArrayList<>();
        Set<Long> seen = new java.util.HashSet<>();
        for (String c : channels) {
            GroupChannelValue v = channel(c);
            if (!seen.add(v.channel())) {
                throw new CliException(ExitCode.USAGE, "channel " + v.channel() + " is given twice");
            }
            values.add(v);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("channel", v.channel());
            m.put("value", Values.json(ChannelValue.TYPE.encode(v.value())));
            m.put("priority", v.overridingPriority().orElse(null));
            shown.add(m);
        }
        WriteGroupRequest request = new WriteGroupRequest(number, level.level(), values,
                inhibitDelay ? Optional.of(true) : Optional.empty());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("group", number);
        fields.put("priority", level.level());
        fields.put("inhibitDelay", inhibitDelay);
        fields.put("layout", Ascii.lower(layout));
        fields.put("channels", shown);
        String summary = "write " + values.size() + (values.size() == 1 ? " channel" : " channels") + " of group "
                + number + " at priority " + level.level() + ": " + String.join(", ", channels);
        Session session = context.session();
        Request planned;
        SafetyGate.Result result;
        if (everyone) {
            Announcement a = new Announcement(Announcement.EVERY_DEVICE, Optional.empty(), "write-group", fields,
                    summary + " on every device, on all networks");
            planned = a;
            result = gate.apply(List.of(a), x -> session.await(session.client().broadcastWriteGroup(request, form)));
        } else {
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            Action a = new Action(dev, Changes.address(context, dev), "write-group", Optional.empty(), fields, summary);
            planned = a;
            result = gate.apply(List.of(a), x -> session.await(session.client().writeGroup(dev, request, form)));
        }
        Changes.writeActions(context, format, SCHEMA, List.of(planned), result, Map.of());
        if (result == SafetyGate.Result.SENT) {
            context.note("note: no device answers this service; read a member of the channel to see the result");
        }
        return ExitCode.SUCCESS.code();
    }

    private static WriteGroupLayout layout(String text) {
        for (WriteGroupLayout l : WriteGroupLayout.values()) {
            if (Ascii.lower(l.name()).replace('_', '-').equals(Ascii.lower(text))) {
                return l;
            }
        }
        throw new CliException(ExitCode.USAGE, "--layout: expected standard, priority-first-tagged-value or "
                + "priority-first-untagged-value");
    }

    private static GroupChannelValue channel(String text) {
        int equals = text.indexOf('=');
        if (equals < 1) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(text) + "': expected CHANNEL=VALUE, such as 3=75");
        }
        long channel = Numbers.of(text.substring(0, equals), "CHANNEL", 0, 65_535);
        String value = text.substring(equals + 1);
        Optional<Long> level = Optional.empty();
        int at = value.lastIndexOf('@');
        if (at >= 0 && !Ascii.lower(value).startsWith("text:")) {
            level = Optional.of(Numbers.of(value.substring(at + 1), "the priority of channel " + channel, 1, 16));
            value = value.substring(0, at);
        }
        BACnetValue v = TypedValues.parse(value).orElseThrow(() -> new CliException(ExitCode.USAGE,
                "'" + Text.escape(text) + "': the value is " + TypedValues.FORMS));
        return new GroupChannelValue(channel, value(v), level);
    }

    /** A value of a property as the value of a channel. */
    static ChannelValue value(BACnetValue v) {
        return switch (v) {
            case BACnetValue.Null n -> new ChannelValue.OfNull();
            case BACnetValue.Real r -> new ChannelValue.OfReal(r.value());
            case BACnetValue.DoubleValue d -> new ChannelValue.OfDouble(d.value());
            case BACnetValue.Unsigned u -> new ChannelValue.OfUnsigned(u.value());
            case BACnetValue.Signed s -> new ChannelValue.OfInteger(s.value());
            case BACnetValue.Enumerated e -> new ChannelValue.OfEnumerated(e.value());
            case BACnetValue.Bool b -> new ChannelValue.OfBoolean(b.value());
            case BACnetValue.CharacterString c -> new ChannelValue.OfCharacterString(c);
            default -> new ChannelValue.Unknown(v);
        };
    }
}
