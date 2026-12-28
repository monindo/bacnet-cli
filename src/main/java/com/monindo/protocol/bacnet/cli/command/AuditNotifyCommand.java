package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.TypedValues;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.type.AuditNotification;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.Recipient;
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

/** {@code bacnet audit-notify}: reports an operation to a device that keeps an audit log, after the safety rules. */
@Command(name = "audit-notify", description = "Report one operation to a device that keeps an audit log "
        + "(ConfirmedAuditNotification or UnconfirmedAuditNotification): who did what, on which device. The device "
        + "records what you give, and cannot check it: report only what happened. Asks for confirmation; --dry-run "
        + "shows the request and sends nothing. The request goes to the audit trail.")
public final class AuditNotifyCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/audit-notify/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final int MAX_COMMENT = 256;

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device that keeps the audit log: an instance (1001), @Name, an alias of the site, or an "
                    + "address.")
    private String device;

    @Option(names = "--operation", paramLabel = "NAME", required = true,
            description = "What was done: read, write, create, delete, life-safety, acknowledge-alarm, "
                    + "device-disable-comm, device-enable-comm, device-reset, device-backup, device-restore, "
                    + "subscription, notification, auditing-failure, network-changes or general.")
    private String operation;

    @Option(names = "--source", paramLabel = "N", required = true,
            description = "The instance of the device that asked for the operation, 0 to 4194302.")
    private Long source;

    @Option(names = "--target", paramLabel = "N", required = true,
            description = "The instance of the device that the operation was on, 0 to 4194302.")
    private Long target;

    @Option(names = "--object", paramLabel = "OBJECT",
            description = "The object of the target: analog-value,10 or av:10.")
    private String object;

    @Option(names = "--property", paramLabel = "PROPERTY", description = "With --object: the property.")
    private String property;

    @Option(names = "--priority", paramLabel = "N", description = "The priority of a write, 1 to 16.")
    private Long priority;

    @Option(names = "--value", paramLabel = "VALUE",
            description = "The value that was written: 21.5, active, null, unsigned:3, text:On and the other forms of "
                    + "write-group.")
    private String value;

    @Option(names = "--error", paramLabel = "CLASS:CODE",
            description = "The operation failed with this error, such as property:write-access-denied. Default: it "
                    + "succeeded.")
    private String error;

    @Option(names = "--comment", paramLabel = "TEXT", description = "A comment of the source, 1 to 256 characters.")
    private String comment;

    @Option(names = "--user", paramLabel = "N", description = "The number of the user, 0 to 65535.")
    private Long user;

    @Option(names = "--role", paramLabel = "N", description = "The number of the role of the user, 0 to 255.")
    private Long role;

    @Option(names = "--unconfirmed", description = "Send the unconfirmed service: the device does not answer.")
    private boolean unconfirmed;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuditNotifyCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "audit-notify");
        gate.checkAllowed();
        OutputFormat format = context.format("audit-notify", OUTPUTS);
        String name = Ascii.lower(operation.strip());
        int code = AuditQueryCommand.OPERATIONS.indexOf(name);
        if (code < 0) {
            throw new CliException(ExitCode.USAGE, "--operation: '" + Text.escape(operation) + "' is not one of "
                    + String.join(", ", AuditQueryCommand.OPERATIONS));
        }
        AuditNotification notification = notification(code);
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Map<String, Object> fields = new LinkedHashMap<>();
        AuditQueryCommand.notification(fields, notification);
        fields.values().removeIf(java.util.Objects::isNull);
        fields.put("confirmed", !unconfirmed);
        Action a = new Action(dev, Changes.address(context, dev), unconfirmed ? "unconfirmed-audit-notification"
                : "confirmed-audit-notification", Optional.empty(), fields, "record '" + name + " by device "
                + source + ", target device " + target + (object == null ? "" : " " + Text.escape(object)) + "'");
        AuditNotificationRequest request = new AuditNotificationRequest(List.of(notification));
        SafetyGate.Result result = gate.apply(List.of(a), x -> session.await(unconfirmed
                ? session.client().sendAuditNotification(dev, request)
                : session.client().auditNotification(dev, request)));
        Changes.writeActions(context, format, SCHEMA, List.of(a), result, Map.of());
        return ExitCode.SUCCESS.code();
    }

    private AuditNotification notification(int code) {
        Numbers.check(source, "--source", 0, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        Numbers.check(target, "--target", 0, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        Numbers.check(priority, "--priority", 1, 16);
        Numbers.check(user, "--user", 0, 65_535);
        Numbers.check(role, "--role", 0, 255);
        if (property != null && object == null) {
            throw new CliException(ExitCode.USAGE, "--property goes with --object");
        }
        if (comment != null && (comment.isEmpty() || comment.length() > MAX_COMMENT)) {
            throw new CliException(ExitCode.USAGE, "--comment: 1 to " + MAX_COMMENT + " characters");
        }
        Optional<BACnetValue> written = Optional.ofNullable(value).map(v -> TypedValues.parse(v).orElseThrow(
                () -> new CliException(ExitCode.USAGE, "--value: the value is " + TypedValues.FORMS)));
        LocalDateTime now = LocalDateTime.ofInstant(context.host().clock().instant(), ZoneId.systemDefault());
        TimeStamp time = new TimeStamp.OfDateTime(new BACnetValue.Date(now.getYear(), now.getMonthValue(),
                now.getDayOfMonth(), now.getDayOfWeek().getValue()), new BACnetValue.Time(now.getHour(),
                now.getMinute(), now.getSecond(), now.getNano() / 10_000_000));
        return new AuditNotification(Optional.of(time), Optional.empty(), device(source), Optional.empty(), code,
                Optional.ofNullable(comment).map(BACnetValue.CharacterString::of), Optional.empty(), Optional.empty(),
                Optional.ofNullable(user), Optional.ofNullable(role), device(target),
                Optional.ofNullable(object).map(ObjectNames::identifier),
                Optional.ofNullable(property).map(p -> PropertyReference.of(PropertyNames.parse(p))),
                Optional.ofNullable(priority), written, Optional.empty(), error());
    }

    private Optional<BACnetError> error() {
        if (error == null) {
            return Optional.empty();
        }
        String[] parts = Ascii.lower(error.strip()).split(":", -1);
        Optional<ErrorClass> kind = ErrorClass.byName(parts[0]);
        Optional<ErrorCode> code = parts.length == 2 ? ErrorCode.byName(parts[1]) : Optional.empty();
        if (kind.isEmpty() || code.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--error: '" + Text.escape(error) + "' is not CLASS:CODE, such as "
                    + "property:write-access-denied");
        }
        return Optional.of(new BACnetError(kind.get(), code.get()));
    }

    private static Recipient device(long instance) {
        return new Recipient.OfDevice(ObjectIdentifier.of(ObjectType.DEVICE, (int) instance));
    }
}
