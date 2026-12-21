package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet epics}: an EPICS-style description of a device, from what it answers. */
@Command(name = "epics", description = "Write an EPICS-style description of a device from what it answers: its "
        + "identity, the services that it executes, its object types, and each object with its properties. It is not "
        + "a conformance statement: what the device initiates, its BIBBs and its fail times need the statement of "
        + "the vendor.")
public final class EpicsCommand extends BaseCommand {

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE);

    /** The names of the character sets of a CharacterString, by their number. */
    private static final Map<Integer, String> CHARSETS = Map.of(0, "ISO 10646 (UTF-8)", 1, "IBM/Microsoft DBCS",
            2, "JIS X 0208", 3, "ISO 10646 (UCS-4)", 4, "ISO 10646 (UCS-2)", 5, "ISO 8859-1");

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--file", paramLabel = "PATH", description = "Write the text to this file instead of the standard "
            + "output.")
    private Path file;

    @Option(names = "--force", description = "With --file: replace the file if it exists.")
    private boolean force;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EpicsCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        context.format("epics", OUTPUTS);
        if (force && file == null) {
            throw new CliException(ExitCode.USAGE, "--force goes with --file");
        }
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        Snapshot s = Snapshots.take(context, List.of(dev), Limits.OBJECTS);
        Snapshot.Device d = s.devices().get(0);
        if (d.error().isPresent()) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + ": the object list cannot be "
                    + "read: " + d.error().get());
        }
        String text = text(d, s.taken());
        if (file == null) {
            context.print(text);
        } else {
            Path path = context.host().directory().resolve(file);
            FileTransfer.writeLocal(path, text.getBytes(StandardCharsets.UTF_8), force);
            context.note("wrote " + path + ": " + d.objects().size() + " objects");
        }
        return Snapshots.partial(s) ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }

    /** The text of the description. */
    static String text(Snapshot.Device d, String taken) {
        ObjectIdentifier self = new ObjectIdentifier(ObjectType.DEVICE, d.instance());
        Snapshot.Item dev = d.object(self).orElse(new Snapshot.Item(self, "none", Map.of(), Map.of()));
        StringBuilder sb = new StringBuilder();
        sb.append("PICS 0\n");
        sb.append("BACnet Protocol Implementation Conformance Statement\n\n");
        sb.append("-- Made by 'bacnet epics' from the answers of device ").append(d.instance()).append(" at ")
                .append(taken).append(".\n");
        sb.append("-- It says what the device answered. It is not a conformance statement, and it does not replace\n");
        sb.append("-- the statement of the vendor.\n\n");
        sb.append("Vendor Name: ").append(quoted(dev, PropertyIdentifier.VENDOR_NAME)).append('\n');
        sb.append("Product Name: ").append(quoted(dev, PropertyIdentifier.MODEL_NAME)).append('\n');
        sb.append("Product Model Number: ").append(quoted(dev, PropertyIdentifier.MODEL_NAME)).append('\n');
        sb.append("Product Description: ").append(quoted(dev, PropertyIdentifier.DESCRIPTION)).append("\n\n");
        sb.append("BIBBs Supported:\n{\n-- A BIBB is a statement of the vendor: the answers of a device do not give it.\n"
                + "}\n\n");
        sb.append("BACnet Standard Application Services Supported:\n{\n");
        sb.append("-- From Protocol_Services_Supported: the services that the device executes. What it initiates is "
                + "not visible.\n");
        dev.value(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED).filter(v -> v instanceof BACnetValue.BitString)
                .ifPresent(v -> {
                    BACnetValue.BitString b = (BACnetValue.BitString) v;
                    for (int i = 0; i < b.length(); i++) {
                        if (b.get(i)) {
                            sb.append(' ').append(Names.of(Names.Kind.SERVICES, i).map(EpicsCommand::title)
                                    .orElse("Service " + i)).append(" Execute\n");
                        }
                    }
                });
        sb.append("}\n\n");
        sb.append("Standard Object-Types Supported:\n{\n");
        sb.append("-- From Protocol_Object_Types_Supported. Createable and Deleteable are not visible without a change "
                + "of the device.\n");
        dev.value(PropertyIdentifier.PROTOCOL_OBJECT_TYPES_SUPPORTED).filter(v -> v instanceof BACnetValue.BitString)
                .ifPresent(v -> {
                    BACnetValue.BitString b = (BACnetValue.BitString) v;
                    for (int i = 0; i < b.length(); i++) {
                        if (b.get(i)) {
                            sb.append(' ').append(title(ObjectType.of(i).name())).append('\n');
                        }
                    }
                });
        sb.append("}\n\n");
        sb.append("Data Link Layer Option:\n{\n-- The link of the path of this client only; other links are not "
                + "visible.\n}\n\n");
        Set<String> charsets = new TreeSet<>();
        for (Snapshot.Item o : d.objects()) {
            o.values().values().forEach(v -> charsets(v, charsets));
        }
        sb.append("Character Sets Supported:\n{\n-- The sets of the character strings that the device returned.\n");
        charsets.forEach(c -> sb.append(' ').append(c).append('\n'));
        sb.append("}\n\n");
        sb.append("Special Functionality:\n{\n");
        dev.value(PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED).ifPresent(v -> sb.append(" Maximum APDU size in octets: ")
                .append(Values.plain(v)).append('\n'));
        dev.value(PropertyIdentifier.SEGMENTATION_SUPPORTED).ifPresent(v -> sb.append(" Segmentation: ")
                .append(value(ObjectType.DEVICE, PropertyIdentifier.SEGMENTATION_SUPPORTED, v)).append('\n'));
        sb.append("}\n\n");
        sb.append("Default Property Value Restrictions:\n{\n-- Not visible from the answers of a device.\n}\n\n");
        sb.append("Fail Times:\n{\n-- Not visible from the answers of a device.\n}\n\n");
        sb.append("List of Objects in Test Device:\n{\n");
        for (int i = 0; i < d.objects().size(); i++) {
            Snapshot.Item o = d.objects().get(i);
            sb.append("  {\n");
            sb.append("    -- read with: ").append(o.method()).append('\n');
            for (Map.Entry<String, BACnetValue> e : o.values().entrySet()) {
                PropertyIdentifier p = PropertyNames.parse(e.getKey());
                sb.append("    ").append(e.getKey()).append(": ").append(value(o.id().type(), p, e.getValue()))
                        .append('\n');
            }
            for (Map.Entry<String, String> e : o.errors().entrySet()) {
                sb.append("    -- ").append(e.getKey()).append(": error ").append(e.getValue()).append('\n');
            }
            sb.append(i + 1 < d.objects().size() ? "  },\n" : "  }\n");
        }
        sb.append("}\n\nEnd of BACnet Protocol Implementation Conformance Statement\n");
        return sb.toString();
    }

    private static String quoted(Snapshot.Item dev, PropertyIdentifier p) {
        return dev.value(p).filter(v -> v instanceof BACnetValue.CharacterString)
                .map(v -> "\"" + Text.oneLine(((BACnetValue.CharacterString) v).text()).replace("\"", "'") + "\"")
                .orElse("\"\"");
    }

    /** A name of the registry as a title: {@code read-property} gives {@code ReadProperty}. */
    static String title(String name) {
        StringBuilder sb = new StringBuilder();
        for (String part : name.split("-")) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }

    /** A value in the EPICS form: text in quotes, lists in braces, bit strings as T and F. */
    static String value(ObjectType type, PropertyIdentifier p, BACnetValue v) {
        return switch (v) {
            case BACnetValue.CharacterString c -> "\"" + Text.oneLine(c.text()).replace("\"", "'") + "\"";
            case BACnetValue.ValueList l -> {
                List<String> items = new ArrayList<>();
                for (BACnetValue x : l.values()) {
                    items.add(value(type, p, x));
                }
                yield "{" + String.join(", ", items) + "}";
            }
            case BACnetValue.BitString b -> {
                List<String> bits = new ArrayList<>();
                for (int i = 0; i < b.length(); i++) {
                    bits.add(b.get(i) ? "T" : "F");
                }
                yield "(" + String.join(",", bits) + ")";
            }
            case BACnetValue.ObjectId o -> "(" + o.value().type().name() + ", " + o.value().instance() + ")";
            case BACnetValue.Bool b -> b.value() ? "TRUE" : "FALSE";
            case BACnetValue.Null n -> "NULL";
            default -> Text.oneLine(Values.display(type, p, v, Values.Labels.NONE));
        };
    }

    private static void charsets(BACnetValue v, Set<String> out) {
        if (v instanceof BACnetValue.CharacterString c) {
            out.add(CHARSETS.getOrDefault(c.charset(), "character set " + c.charset()));
        } else if (v instanceof BACnetValue.ValueList l) {
            l.values().forEach(x -> charsets(x, out));
        } else if (v instanceof BACnetValue.Constructed c) {
            c.values().forEach(x -> charsets(x, out));
        }
    }
}
