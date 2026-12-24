package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet enrollments}: the event sources of a device (GetEnrollmentSummary). */
@Command(name = "enrollments", description = "List the objects of a device that report events, with their event "
        + "type, state, priority and Notification Class (GetEnrollmentSummary). Many devices do not execute this "
        + "optional service. It changes nothing.")
public final class EnrollmentsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/enrollments/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--acknowledgment", paramLabel = "FILTER",
            description = "all, acked or not-acked. Default: all.")
    private String acknowledgment;

    @Option(names = "--class", paramLabel = "N", description = "Only this Notification Class.")
    private Long notificationClass;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EnrollmentsCommand(Context context) {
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
        OutputFormat format = context.format("enrollments", OUTPUTS);
        EnrollmentFilter.Acknowledgment ack = switch (acknowledgment == null ? "all" : Ascii.lower(acknowledgment)) {
            case "all" -> EnrollmentFilter.Acknowledgment.ALL;
            case "acked" -> EnrollmentFilter.Acknowledgment.ACKED;
            case "not-acked" -> EnrollmentFilter.Acknowledgment.NOT_ACKED;
            default -> throw new CliException(ExitCode.USAGE, "--acknowledgment: all, acked or not-acked");
        };
        if (notificationClass != null && (notificationClass < 0 || notificationClass > 4_194_302)) {
            throw new CliException(ExitCode.USAGE, "--class: 0 to 4194302");
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        EnrollmentFilter filter = new EnrollmentFilter(ack, null, null, null, null,
                notificationClass == null ? OptionalLong.empty() : OptionalLong.of(notificationClass));
        List<EnrollmentSummary> list = session.await(session.client().getEnrollmentSummary(dev, filter));
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("enrollments", list.stream().map(e -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("object", Values.object(e.object()));
                m.put("eventType", e.eventType().name());
                m.put("eventState", e.eventState().name());
                m.put("priority", e.priority());
                m.put("notificationClass", e.notificationClass().isPresent() ? e.notificationClass().getAsLong() : null);
                return m;
            }).toList());
            context.println(Json.write(doc, true));
        } else {
            Table table = new Table("OBJECT", "EVENT TYPE", "STATE", "PRIORITY", "CLASS");
            for (EnrollmentSummary e : list) {
                table.row(Values.object(e.object()), e.eventType().name(), e.eventState().name(), e.priority(),
                        e.notificationClass().isPresent() ? e.notificationClass().getAsLong() : "");
            }
            context.print(table.render());
        }
        return ExitCode.SUCCESS.code();
    }
}
