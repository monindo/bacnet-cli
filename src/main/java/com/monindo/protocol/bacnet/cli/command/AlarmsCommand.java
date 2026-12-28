package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet alarms}: the active and unacknowledged events of devices. */
@Command(name = "alarms", description = "List the events of devices that are not normal or not acknowledged, with "
        + "GetEventInformation; GetAlarmSummary when the device does not execute it. With --all, the devices "
        + "come from a discovery.")
public final class AlarmsCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/alarms/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE", arity = "0..*",
            description = "The devices: instances (1001), @Name, aliases of the site, or addresses.")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a discovery.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to wait for the answers of the discovery, 1s to 60s. Default: 3s.")
    private Duration wait;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AlarmsCommand(Context context) {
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
        OutputFormat format = context.format("alarms", OUTPUTS);
        List<DeviceIdentifier> targets = Targets.of(context, devices, all, wait, "alarms");
        List<Object> results = new ArrayList<>();
        Table table = new Table("DEVICE", "OBJECT", "STATE", "NOT ACKNOWLEDGED", "TIME");
        int succeeded = 0;
        BACnetException first = null;
        boolean anyTruncated = false;
        int step = 0;
        for (DeviceIdentifier dev : targets) {
            context.host().progress().step("device", step++, targets.size());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("device", dev.instance());
            List<Object> events = new ArrayList<>();
            try {
                boolean[] truncated = {false};
                List<EventSummary> list;
                String method = "event-information";
                List<AlarmSummary> alarms = null;
                try {
                    list = Events.read(context, dev, truncated);
                } catch (BACnetException e) {
                    if (!Failure.unsupported(e)) {
                        throw e;
                    }
                    method = "alarm-summary";
                    list = List.of();
                    alarms = context.session().await(context.session().client().getAlarmSummary(dev));
                }
                m.put("method", method);
                for (EventSummary s : list) {
                    events.add(Events.json(s));
                    String state = s.eventState().name();
                    table.row(dev.instance(), Values.object(s.object()), state,
                            String.join(" ", Events.unacknowledged(s.acknowledgedTransitions())),
                            orEmpty(Times.timeStamp(s.eventTimeStamps().get(Events.transitionInto(state)))));
                }
                if (alarms != null) {
                    for (AlarmSummary a : alarms) {
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("object", Values.object(a.object()));
                        e.put("eventState", a.alarmState().name());
                        e.put("unacknowledged", Events.unacknowledged(a.acknowledgedTransitions()));
                        events.add(e);
                        table.row(dev.instance(), Values.object(a.object()), a.alarmState().name(),
                                String.join(" ", Events.unacknowledged(a.acknowledgedTransitions())), "");
                    }
                }
                m.put("events", events);
                m.put("truncated", truncated[0]);
                anyTruncated |= truncated[0];
                m.put("error", null);
                succeeded++;
            } catch (BACnetException e) {
                if (first == null) {
                    first = e;
                }
                m.put("method", null);
                m.put("events", events);
                m.put("truncated", false);
                m.put("error", Failure.json(e));
                context.note("warning: device " + dev.instance() + ": " + Failure.text(e));
            }
            results.add(m);
        }
        if (anyTruncated) {
            context.note("note: a device has more events than the limit; the others are left out");
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("devices", results);
            context.println(Json.write(doc, true));
        } else {
            context.print(table.render());
        }
        if (first == null && anyTruncated) {
            return ExitCode.PARTIAL.code();
        }
        return Failure.exit(succeeded, first);
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Guard against an empty selection. */
    static void requireTargets(List<String> devices, boolean all, String command) {
        if (devices.isEmpty() && !all) {
            throw new CliException(ExitCode.USAGE, "bacnet " + command + " needs devices, or --all");
        }
        if (!devices.isEmpty() && all) {
            throw new CliException(ExitCode.USAGE, "give devices or --all, not both");
        }
    }
}
