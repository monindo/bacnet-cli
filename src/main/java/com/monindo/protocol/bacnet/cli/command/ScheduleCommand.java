package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.LineDiff;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.cli.resolve.ScheduleText;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DateRange;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

/** {@code bacnet schedule}: the weekly and exception schedules of a Schedule object, as text. */
@Command(name = "schedule", description = "Show the weekly schedule and the exception schedule of a Schedule object "
        + "as text, or write them from a file of that text.")
public final class ScheduleCommand extends BaseCommand {

    /** The datatype of Weekly_Schedule. */
    static final Datatype<List<DailySchedule>> WEEKLY = Datatypes.listOf(DailySchedule.TYPE);
    /** The datatype of Exception_Schedule. */
    static final Datatype<List<SpecialEvent>> EXCEPTIONS = Datatypes.listOf(SpecialEvent.TYPE);

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public ScheduleCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return List.of();
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() {
        throw new CliException(ExitCode.USAGE, "bacnet schedule needs a command: show or set");
    }

    /**
     * What a device gives about a schedule.
     *
     * @param weeklyRaw the value of Weekly_Schedule, if the device has it
     * @param exceptionsRaw the value of Exception_Schedule, if the device has it
     * @param weekly the weekly schedule, decoded
     * @param exceptions the exception schedule, decoded
     * @param valueType the value type of the schedule
     * @param header the comment lines of the text
     */
    record Current(Optional<BACnetValue> weeklyRaw, Optional<BACnetValue> exceptionsRaw,
            Optional<List<DailySchedule>> weekly, Optional<List<SpecialEvent>> exceptions, String valueType,
            List<String> header, Optional<BACnetValue> scheduleDefault, Optional<DateRange> effectivePeriod) {
    }

    /** Reads a schedule. */
    static Current read(Context context, DeviceIdentifier dev, ObjectIdentifier o) throws BACnetException,
            InterruptedException {
        if (!o.type().equals(ObjectType.SCHEDULE)) {
            throw new CliException(ExitCode.USAGE, Values.object(o) + " is not a Schedule object");
        }
        List<PropertyResult> r = Reads.batch(context, dev, List.of(Reads.ref(o, PropertyIdentifier.WEEKLY_SCHEDULE),
                Reads.ref(o, PropertyIdentifier.EXCEPTION_SCHEDULE), Reads.ref(o, PropertyIdentifier.SCHEDULE_DEFAULT),
                Reads.ref(o, PropertyIdentifier.EFFECTIVE_PERIOD), Reads.ref(o, PropertyIdentifier.PRESENT_VALUE),
                Reads.ref(o, PropertyIdentifier.OBJECT_NAME)));
        if (r.get(0).value().isEmpty() && r.get(1).value().isEmpty()) {
            throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " of device " + dev.instance()
                    + " gives neither Weekly_Schedule nor Exception_Schedule"
                    + r.get(0).error().map(e -> " (" + Reads.errorText(e) + ")").orElse(""));
        }
        Optional<List<DailySchedule>> weekly;
        Optional<List<SpecialEvent>> exceptions;
        Optional<DateRange> period;
        try {
            weekly = r.get(0).value().isPresent() ? Optional.of(WEEKLY.decode(r.get(0).value().get()))
                    : Optional.empty();
            exceptions = r.get(1).value().isPresent() ? Optional.of(EXCEPTIONS.decode(r.get(1).value().get()))
                    : Optional.empty();
            period = r.get(3).value().isPresent() ? Optional.of(DateRange.TYPE.decode(r.get(3).value().get()))
                    : Optional.empty();
        } catch (BACnetProtocolException e) {
            throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " of device " + dev.instance()
                    + " gives a schedule that does not decode: " + Text.oneLine(e.getMessage()));
        }
        Optional<BACnetValue> def = r.get(2).value();
        String type = def.flatMap(ScheduleText::typeOf).orElse(null);
        if (type == null) {
            type = weekly.stream().flatMap(List::stream).flatMap(d -> d.daySchedule().stream())
                    .map(tv -> ScheduleText.typeOf(tv.value())).flatMap(Optional::stream).findFirst()
                    .orElse("real");
        }
        List<String> header = new ArrayList<>();
        header.add(Values.object(o) + " of device " + dev.instance()
                + r.get(5).value().filter(v -> v instanceof BACnetValue.CharacterString)
                        .map(v -> ": " + Text.oneLine(((BACnetValue.CharacterString) v).text())).orElse(""));
        period.ifPresent(p -> header.add("effective period: " + ScheduleText.value(p.startDate()) + " to "
                + ScheduleText.value(p.endDate())));
        def.ifPresent(v -> header.add("schedule default: " + ScheduleText.value(v)));
        r.get(4).value().ifPresent(v -> header.add("present value: " + ScheduleText.value(v)));
        return new Current(r.get(0).value(), r.get(1).value(), weekly, exceptions, type, header, def, period);
    }

    /** {@code bacnet schedule show}. */
    @Command(name = "show", description = "Show the weekly schedule and the exception schedule of a Schedule object, "
            + "as the text that 'bacnet schedule set' reads.")
    public static final class Show extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/schedule/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "SCHEDULE", description = "The Schedule object: schedule,1 or its name.")
        private String object;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Show(Context context) {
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
            OutputFormat format = context.format("schedule show", OUTPUTS);
            DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
            ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
            Current c = read(context, dev, o);
            String text = ScheduleText.write(c.header(), c.valueType(), c.weekly(), c.exceptions());
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("object", Values.object(o));
                doc.put("valueType", c.valueType());
                doc.put("weekly", c.weekly().map(w -> (Object) new Json.Raw(BACnetJson.write(WEEKLY, w)))
                        .orElse(null));
                doc.put("exceptions", c.exceptions().map(e -> (Object) new Json.Raw(BACnetJson.write(EXCEPTIONS,
                        e))).orElse(null));
                doc.put("scheduleDefault", c.scheduleDefault().map(Values::json).orElse(null));
                doc.put("effectivePeriod", c.effectivePeriod().map(p -> (Object) new Json.Raw(
                        BACnetJson.write(DateRange.TYPE, p))).orElse(null));
                doc.put("text", text);
                context.println(Json.write(doc, true));
            } else {
                context.print(text);
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet schedule set}: writes a schedule from its text, after a diff and the safety rules. */
    @Command(name = "set", description = "Write the weekly schedule, the exception schedule or both of a Schedule "
            + "object from a file in the text of 'bacnet schedule show'. Shows the difference, then asks for "
            + "confirmation; --dry-run shows it and sends nothing. Each request goes to the audit trail.")
    public static final class Set extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/schedule-set/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "SCHEDULE", description = "The Schedule object: schedule,1 or its name.")
        private String object;

        @Parameters(index = "2", paramLabel = "FILE", description = "The text of the schedule, as 'bacnet schedule "
                + "show' writes it. A part that the file does not have (weekly or exceptions) does not change.")
        private Path file;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Set(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "schedule set");
            gate.checkAllowed();
            OutputFormat format = context.format("schedule set", OUTPUTS);
            Path path = context.host().directory().resolve(file);
            String text;
            try {
                text = SecureFiles.read(path, Limits.MAX_CONFIG_BYTES);
            } catch (IOException e) {
                throw new CliException(ExitCode.USAGE, path + " cannot be read: " + SecureFiles.reason(e));
            }
            ScheduleText.Parsed wanted = ScheduleText.read(Yaml.readMap(text, path.toString()));
            Session session = context.session();
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
            Current c = read(context, dev, o);
            List<Change> plan = new ArrayList<>();
            if (wanted.weekly().isPresent()) {
                if (c.weekly().isEmpty()) {
                    throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " has no Weekly_Schedule");
                }
                if (!wanted.weekly().get().equals(c.weekly().get())) {
                    plan.add(new Change(dev, Changes.address(context, dev), o,
                            PropertyReference.of(PropertyIdentifier.WEEKLY_SCHEDULE), Optional.empty(), c.weeklyRaw(),
                            WEEKLY.encode(wanted.weekly().get())));
                }
            }
            if (wanted.exceptions().isPresent()) {
                if (c.exceptions().isEmpty()) {
                    throw new CliException(ExitCode.DEVICE_ERROR, Values.object(o) + " has no Exception_Schedule");
                }
                if (!wanted.exceptions().get().equals(c.exceptions().get())) {
                    plan.add(new Change(dev, Changes.address(context, dev), o,
                            PropertyReference.of(PropertyIdentifier.EXCEPTION_SCHEDULE), Optional.empty(),
                            c.exceptionsRaw(), EXCEPTIONS.encode(wanted.exceptions().get())));
                }
            }
            String before = ScheduleText.write(List.of(), wanted.valueType(),
                    wanted.weekly().isPresent() ? c.weekly() : Optional.empty(),
                    wanted.exceptions().isPresent() ? c.exceptions() : Optional.empty());
            String after = ScheduleText.write(List.of(), wanted.valueType(), wanted.weekly(), wanted.exceptions());
            List<String> diff = LineDiff.diff(before, after);
            if (plan.isEmpty()) {
                context.note("note: the schedule is the same as the file. Nothing was sent.");
            } else if (format != OutputFormat.JSON) {
                diff.forEach(context::println);
            }
            SafetyGate.Result result = plan.isEmpty() ? SafetyGate.Result.SENT : gate.apply(plan, ch -> {
                context.trace("WriteProperty " + SafetyGate.describe(ch));
                session.await(session.client().writeProperty(ch.device(), ch.object(), ch.property(), ch.value()));
            });
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("object", Values.object(o));
                doc.put("dryRun", result == SafetyGate.Result.DRY_RUN);
                doc.put("sent", result == SafetyGate.Result.SENT && !plan.isEmpty());
                doc.put("properties", plan.stream().map(ch -> ch.property().property().name()).toList());
                doc.put("diff", diff);
                context.println(Json.write(doc, true));
            } else if (!plan.isEmpty()) {
                for (Change ch : plan) {
                    context.println((result == SafetyGate.Result.DRY_RUN ? "dry run, not sent: " : "sent: ")
                            + ch.property().property().name() + " of " + Values.object(o) + " on device "
                            + dev.instance());
                }
            }
            return ExitCode.SUCCESS.code();
        }
    }
}
