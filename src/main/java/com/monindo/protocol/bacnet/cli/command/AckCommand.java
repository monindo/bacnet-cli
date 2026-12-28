package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet ack}: acknowledges one transition of an event, after the safety rules. */
@Command(name = "ack", description = "Acknowledge one transition of an event of an object (AcknowledgeAlarm). The "
        + "time stamp to acknowledge comes from GetEventInformation. Asks for confirmation; --dry-run shows the "
        + "request and sends nothing. The request goes to the audit trail.")
public final class AckCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/ack/1";
    /** The longest acknowledgement source. */
    static final int MAX_SOURCE = 64;

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Parameters(index = "1", paramLabel = "OBJECT", description = "The object of the event: analog-input,1, ai:1, "
            + "AI1 or its name.")
    private String object;

    @Parameters(index = "2", paramLabel = "TRANSITION",
            description = "The transition to acknowledge: to-offnormal, to-fault or to-normal.")
    private String transition;

    @Option(names = "--state", paramLabel = "STATE",
            description = "The event state that you acknowledge, such as high-limit. Default: fault for to-fault, "
                    + "normal for to-normal, and for to-offnormal the state of the object when it is not normal, "
                    + "else offnormal.")
    private String state;

    @Option(names = "--source", paramLabel = "TEXT",
            description = "Who acknowledges: the name of an operator or a process, 1 to 64 characters. Default: "
                    + "bacnet-cli.")
    private String source;

    @Option(names = "--process-id", paramLabel = "N",
            description = "The identifier of the acknowledging process, 0 to 4294967295. Default: 0.")
    private Long processId;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AckCommand(Context context) {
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

    /** The event state to acknowledge for a transition: 0 to-offnormal, 1 to-fault, 2 to-normal. */
    static EventState state(EventSummary summary, int index) {
        return switch (index) {
            case 1 -> EventState.FAULT;
            case 2 -> EventState.NORMAL;
            default -> summary.eventState().equals(EventState.NORMAL) || summary.eventState().equals(EventState.FAULT)
                    ? EventState.OFFNORMAL : summary.eventState();
        };
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "ack");
        gate.checkAllowed();
        OutputFormat format = context.format("ack", OUTPUTS);
        int index = Events.TRANSITIONS.indexOf(Ascii.lower(transition));
        if (index < 0) {
            throw new CliException(ExitCode.USAGE, "TRANSITION: expected to-offnormal, to-fault or to-normal");
        }
        String who = source == null ? "bacnet-cli" : source;
        if (who.isEmpty() || who.length() > MAX_SOURCE) {
            throw new CliException(ExitCode.USAGE, "--source: 1 to " + MAX_SOURCE + " characters");
        }
        long process = processId == null ? 0 : processId;
        if (process < 0 || process > 0xFFFF_FFFFL) {
            throw new CliException(ExitCode.USAGE, "--process-id: must be 0 to 4294967295");
        }
        Optional<EventState> given = Optional.empty();
        if (state != null) {
            given = Optional.of(EventState.byName(Ascii.lower(state)).orElseThrow(() -> new CliException(
                    ExitCode.USAGE, "--state: not an event state; give a name such as high-limit or fault")));
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
        EventSummary summary = Events.read(context, dev, new boolean[1]).stream()
                .filter(s -> s.object().equals(o)).findFirst()
                .orElseThrow(() -> new CliException(ExitCode.USAGE, "device " + dev.instance() + " lists no event "
                        + "of " + Values.object(o) + ": it is normal and acknowledged. Nothing was sent."));
        String name = Events.TRANSITIONS.get(index);
        if (Events.acknowledged(summary.acknowledgedTransitions(), index)) {
            context.note("note: " + name + " of " + Values.object(o) + " is acknowledged already. Nothing was sent.");
            Changes.writeActions(context, format, SCHEMA, List.of(), SafetyGate.Result.SENT, Map.of());
            return ExitCode.SUCCESS.code();
        }
        TimeStamp stamp = summary.eventTimeStamps().get(index);
        EventState acked = given.orElseGet(() -> state(summary, index));
        LocalDateTime now = LocalDateTime.ofInstant(context.host().clock().instant(), ZoneId.systemDefault());
        TimeStamp ackTime = new TimeStamp.OfDateTime(Times.date(now), Times.time(now));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("transition", name);
        fields.put("eventState", acked.name());
        fields.put("timeStamp", Times.timeStamp(stamp));
        fields.put("source", who);
        fields.put("processId", process);
        Action ack = new Action(dev, Changes.address(context, dev), "acknowledge-alarm", Optional.of(o), fields,
                "acknowledge " + name + " (" + acked.name() + ") of " + Values.object(o));
        SafetyGate.Result result = gate.apply(List.of(ack), a -> {
            context.trace("AcknowledgeAlarm " + SafetyGate.describe(a));
            session.await(session.client().acknowledgeAlarm(dev, process, o, acked, stamp, who, ackTime));
        });
        Changes.writeActions(context, format, SCHEMA, List.of(ack), result, Map.of());
        return ExitCode.SUCCESS.code();
    }
}
