package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet create}: CreateObject, after the safety rules. */
@Command(name = "create", description = "Create an object in a device (CreateObject), with the initial values of a "
        + "YAML file. Asks for confirmation; --dry-run shows the request and sends nothing. The request goes to the "
        + "audit trail.")
public final class CreateCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/create/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "TYPE", description = "The object type: analog-value, av, …")
    private String type;

    @Option(names = "--instance", paramLabel = "N",
            description = "The instance of the new object, 0 to 4194302. Default: the device chooses it.")
    private Integer instance;

    @Option(names = "--name", paramLabel = "TEXT", description = "The Object_Name of the new object.")
    private String name;

    @Option(names = "--props", paramLabel = "FILE",
            description = "A YAML file of initial values: a property name, then its value as for 'bacnet write'; "
                    + "the JSON form of a value is a text that starts with { or [.")
    private Path props;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public CreateCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "create");
        gate.checkAllowed();
        OutputFormat format = context.format("create", OUTPUTS);
        ObjectType t = ObjectNames.type(type);
        if (instance != null && (instance < 0 || instance > 4_194_302)) {
            throw new CliException(ExitCode.USAGE, "--instance: must be 0 to 4194302");
        }
        List<PropertyValue> values = new ArrayList<>();
        Map<String, Object> shown = new LinkedHashMap<>();
        if (name != null) {
            BACnetValue v = BACnetValue.CharacterString.of(name);
            values.add(PropertyValue.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME), v));
            shown.put(PropertyIdentifier.OBJECT_NAME.name(), Values.json(v));
        }
        if (props != null) {
            Path file = context.host().directory().resolve(props);
            String text;
            try {
                text = SecureFiles.read(file, Limits.MAX_CONFIG_BYTES);
            } catch (IOException e) {
                throw new CliException(ExitCode.USAGE, file + " cannot be read: " + SecureFiles.reason(e));
            }
            Yaml.YamlMap m = Yaml.readMap(text, file.toString());
            for (String key : m.keys()) {
                PropertyIdentifier p = PropertyNames.parse(key);
                Yaml.YamlValue y = m.value(key).orElseThrow();
                String raw = y.text();
                String strip = raw.strip();
                boolean json = strip.startsWith("{") || strip.startsWith("[");
                BACnetValue v = ValueParser.parse(t, p, OptionalLong.empty(), raw, json, List.of());
                if (shown.containsKey(p.name())) {
                    throw y.error(p.name() + " is given twice");
                }
                values.add(PropertyValue.of(PropertyReference.of(p), v));
                shown.put(p.name(), Values.json(v));
            }
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("type", t.name());
        fields.put("instance", instance);
        fields.put("values", shown);
        Optional<ObjectIdentifier> id = instance == null ? Optional.empty()
                : Optional.of(ObjectIdentifier.of(t, instance));
        Action create = new Action(dev, Changes.address(context, dev), "create-object", id, fields,
                "create " + id.map(Values::object).orElse("an object of type " + t.name())
                        + (values.isEmpty() ? "" : " with " + values.size() + " initial values"));
        ObjectIdentifier[] made = new ObjectIdentifier[1];
        SafetyGate.Result result = gate.apply(List.of(create), a -> {
            context.trace("CreateObject " + SafetyGate.describe(a));
            made[0] = session.await(id.isPresent() ? session.client().createObject(dev, id.get(), values)
                    : session.client().createObject(dev, t, values));
        });
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("created", made[0] == null ? null : Values.object(made[0]));
        if (made[0] != null && format != OutputFormat.JSON) {
            context.println("created: " + Values.object(made[0]));
        }
        Changes.writeActions(context, format, SCHEMA, List.of(create), result, extra);
        return ExitCode.SUCCESS.code();
    }
}
