package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorCode;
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
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet write}: writes one property, after the safety rules. */
@Command(name = "write", description = "Write one property (default: present-value). A commandable property needs "
        + "--priority, or the default priority of the site. Asks for confirmation; --dry-run shows the request and "
        + "sends nothing. Each request goes to the audit trail.")
public final class WriteCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/write/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT", description = "The object: analog-output,1, ao:1, AO1 or its name.")
    private String object;

    @Parameters(index = "2", paramLabel = "VALUE",
            description = "The value, read with the datatype of the property: 21.5, active, inactive, a state number "
                    + "or text, a text, or null to relinquish.")
    private String value;

    @Option(names = "--property", paramLabel = "PROPERTY",
            description = "The property: a name, a short form or a number. Default: present-value.")
    private String property;

    @Option(names = "--priority", paramLabel = "N",
            description = "The write priority, 1 (highest) to 16. Needed for a commandable property, unless the site "
                    + "has a default priority.")
    private Integer priority;

    @Option(names = "--index", paramLabel = "N", description = "The array index, 1 to 4294967295.")
    private Long index;

    @Option(names = "--json-value", description = "The VALUE is the JSON form of the value.")
    private boolean jsonValue;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public WriteCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "write");
        gate.checkAllowed();
        OutputFormat format = context.format("write", OUTPUTS);
        if (index != null && (index < 1 || index > 0xFFFF_FFFFL)) {
            throw new CliException(ExitCode.USAGE, "--index: must be 1 to 4294967295");
        }
        PropertyIdentifier p = property == null ? PropertyIdentifier.PRESENT_VALUE : PropertyNames.parse(property);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
        PropertyReference ref = index == null ? PropertyReference.of(p) : PropertyReference.of(p, index);
        boolean pv = p.equals(PropertyIdentifier.PRESENT_VALUE) && index == null;
        boolean states = !jsonValue && ValueParser.needsStateTexts(o.type(), p, value);
        List<Map.Entry<ObjectIdentifier, PropertyReference>> refs = new ArrayList<>();
        refs.add(Map.entry(o, ref));
        if (pv) {
            refs.add(Reads.ref(o, PropertyIdentifier.PRIORITY_ARRAY));
        }
        if (states) {
            refs.add(Reads.ref(o, PropertyIdentifier.STATE_TEXT));
        }
        List<PropertyResult> plan = Reads.batch(context, dev, refs);
        Optional<BACnetValue> before = plan.get(0).value();
        boolean commandable = pv && plan.get(1).value().filter(v -> v instanceof BACnetValue.ValueList l
                && l.values().size() == 16).isPresent();
        boolean agent = context.host().agent().isPresent();
        // An agent never gets a priority that it did not give: not the default of the site either.
        Optional<Priority> prio = agent && priority == null ? Optional.empty() : Changes.priority(context, priority);
        boolean noArray = !pv || plan.get(1).error()
                .filter(e -> e.errorCode().equals(ErrorCode.UNKNOWN_PROPERTY)).isPresent();
        if (agent && prio.isEmpty() && !noArray) {
            throw new CliException(ExitCode.REFUSED, "refused: " + Values.object(o) + " present-value "
                    + (commandable ? "has a priority array: give a priority of the mcp.writable list of the site "
                    + "profile" : "can have a priority array, because the device did not say that it has none")
                    + ". Nothing was sent.");
        }
        if (commandable && prio.isEmpty()) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " present-value is commandable: give "
                    + "--priority 1 to 16 (8 is the manual operator), or a default-priority in the site profile. "
                    + "Nothing was sent.");
        }
        if (!commandable && prio.isPresent()) {
            if (noArray && priority == null) {
                prio = Optional.empty(); // some devices refuse a priority there, and nobody asked for it in this command
                context.note("note: " + Values.object(o) + " " + p.name() + " has no priority array: the default priority "
                        + "of the site is not sent");
            } else {
                context.note("note: " + Values.object(o) + " " + p.name() + " has no priority array: the device ignores "
                        + "the priority, or refuses the write");
            }
        }
        List<String> stateTexts = List.of();
        if (states) {
            PropertyResult st = plan.get(plan.size() - 1);
            if (st.value().isPresent()) {
                stateTexts = Values.elements(st.value().get()).stream().map(v -> v instanceof BACnetValue.CharacterString c
                        ? c.text() : Values.plain(v)).toList();
            }
        }
        BACnetValue sent = ValueParser.parse(o.type(), p, index == null ? OptionalLong.empty()
                : OptionalLong.of(index), value, jsonValue, stateTexts);
        if (sent instanceof BACnetValue.Null && commandable) {
            context.note("note: null relinquishes the command at priority " + prio.orElseThrow().level());
        }
        Change change = new Change(dev, Changes.address(context, dev), o, ref, prio, before, sent);
        SafetyGate.Result result = gate.apply(List.of(change), c -> {
            context.trace("WriteProperty " + SafetyGate.describe(c));
            if (c.priority().isPresent()) {
                session.await(session.client().writeProperty(c.device(), c.object(), c.property(), c.value(),
                        c.priority().get()));
            } else {
                session.await(session.client().writeProperty(c.device(), c.object(), c.property(), c.value()));
            }
        });
        Changes.write(context, format, SCHEMA, List.of(change), result);
        return ExitCode.SUCCESS.code();
    }
}
