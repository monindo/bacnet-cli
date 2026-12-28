package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet restore}: the restore procedure of a device, from a backup set. */
@Command(name = "restore", description = "Restore the configuration of a device from a directory that 'bacnet "
        + "backup' wrote: check the files against backup.json, start-restore, wait until the device is ready, write "
        + "each file, then end-restore. After a failure, and on Ctrl+C, sends abort-restore. The password comes from "
        + "the site profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt. Asks for confirmation; "
        + "--dry-run shows the requests and sends nothing.")
public final class RestoreCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/restore/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    private static final Pattern FILE = Pattern.compile("file,([0-9]{1,7})");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--dir", paramLabel = "DIR", required = true,
            description = "The directory of the backup, with its backup.json.")
    private Path dir;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public RestoreCommand(Context context) {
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

    /** One file of a backup set, read and checked. */
    record Item(ObjectIdentifier object, FileTransfer.Content content, String sha256) {
    }

    /**
     * Reads a backup set: {@code backup.json}, then each file, checked against its hash.
     *
     * @param dir the directory
     * @return the device of the backup, and its files
     * @throws CliException with {@link ExitCode#USAGE} when the set is not valid
     */
    static Map.Entry<Integer, List<Item>> read(Path dir) {
        Path manifest = dir.resolve(Backups.MANIFEST);
        Map<String, Object> doc;
        try {
            doc = JsonReader.readObject(SecureFiles.read(manifest, Limits.MAX_CONFIG_BYTES));
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, manifest + " cannot be read: " + SecureFiles.reason(e));
        } catch (JsonException e) {
            throw new CliException(ExitCode.USAGE, manifest + " is not valid JSON: " + e.getMessage());
        }
        if (!Backups.SCHEMA.equals(doc.get("schema"))) {
            throw new CliException(ExitCode.USAGE, manifest + ": the schema is not " + Backups.SCHEMA);
        }
        if (!(doc.get("device") instanceof Long d) || d < 0 || d > 4194302) {
            throw new CliException(ExitCode.USAGE, manifest + ": device must be 0 to 4194302");
        }
        if (!(doc.get("files") instanceof List<?> files) || files.isEmpty() || files.size() > 1000) {
            throw new CliException(ExitCode.USAGE, manifest + ": files must list 1 to 1000 files");
        }
        List<Item> items = new ArrayList<>();
        long total = 0;
        for (Object o : files) {
            if (!(o instanceof Map<?, ?> m) || !(m.get("object") instanceof String obj)
                    || !(m.get("access") instanceof String access) || !(m.get("file") instanceof String name)
                    || !(m.get("sha256") instanceof String sha) || !SHA256.matcher(sha).matches()) {
                throw new CliException(ExitCode.USAGE, manifest + ": each file has object, access, file and sha256");
            }
            Matcher f = FILE.matcher(obj);
            boolean record = access.equals("record");
            if (!f.matches() || !record && !access.equals("stream")) {
                throw new CliException(ExitCode.USAGE, manifest + ": '" + Text.escape(obj) + "' with access '"
                        + Text.escape(access) + "' is not a File object with stream or record access");
            }
            ObjectIdentifier id = ObjectIdentifier.of(ObjectType.FILE, Integer.parseInt(f.group(1)));
            if (!name.equals(Backups.fileName(id, record))) {
                throw new CliException(ExitCode.USAGE, manifest + ": the file of " + obj + " must be "
                        + Backups.fileName(id, record));
            }
            FileTransfer.Content c = FileTransfer.readLocal(dir.resolve(name), record, Limits.MAX_FILE_BYTES - total);
            byte[] raw = record ? FileTransfer.localRecords(c.records()) : c.octets();
            if (!MessageDigest.isEqual(FileTransfer.sha256(raw).getBytes(StandardCharsets.US_ASCII),
                    sha.getBytes(StandardCharsets.US_ASCII))) {
                throw new CliException(ExitCode.USAGE, dir.resolve(name) + " has changed since the backup: its "
                        + "SHA-256 is not the one of " + Backups.MANIFEST);
            }
            total += record ? c.records().stream().mapToLong(r -> r.length).sum() : c.octets().length;
            items.add(new Item(id, c, sha));
        }
        return Map.entry(d.intValue(), items);
    }

    /** The write of each file, for the plan and the audit trail. */
    static List<Action> writes(Context context, DeviceIdentifier dev, List<Item> items) {
        List<Action> writes = new ArrayList<>();
        for (Item i : items) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("size", i.content().size());
            fields.put("access", i.content().record() ? "record" : "stream");
            fields.put("sha256", i.sha256());
            writes.add(new Action(dev, Changes.address(context, dev), "atomic-write-file", Optional.of(i.object()),
                    fields, "write " + Values.object(i.object()) + " (" + i.content().size()
                            + (i.content().record() ? " records)" : " octets)")));
        }
        return writes;
    }

    /**
     * The body of the procedure: start-restore, each file, end-restore.
     *
     * @param start the request that starts it, for the audit trail
     * @param end the request that ends it, for the audit trail
     * @param prepare the Restore_Preparation_Time of the device, in seconds
     * @param notes gets what the device did in another way
     */
    static void send(Context context, SafetyGate gate, Backups.Procedure proc, DeviceIdentifier dev,
            Action start, Action end, List<Item> items, long prepare, List<String> notes)
            throws BACnetException, InterruptedException {
        proc.begin(start);
        proc.waitState(Backups.PERFORMING_RESTORE, Backups.RESTORE_FAILURE, prepare);
        List<ObjectIdentifier> listed = Backups.configurationFiles(context, dev);
        for (Item i : items) {
            if (!listed.contains(i.object())) {
                throw new CliException(ExitCode.DEVICE_ERROR, Values.object(i.object()) + " is not in the "
                        + "Configuration_Files of device " + dev.instance());
            }
        }
        List<Action> writes = writes(context, dev, items);
        for (int k = 0; k < writes.size(); k++) {
            Item i = items.get(k);
            context.host().progress().step("file", k, writes.size());
            gate.send(writes.get(k), a -> {
                String note = FileTransfer.write(context, dev, i.object(), i.content(), proc::check);
                if (note != null) {
                    notes.add(Values.object(i.object()) + ": " + note);
                }
            });
        }
        proc.end(end);
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "restore");
        gate.checkAllowed();
        OutputFormat format = context.format("restore", OUTPUTS);
        Path in = context.host().directory().resolve(dir);
        Map.Entry<Integer, List<Item>> set = read(in);
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        if (dev.instance() != set.getKey()) {
            throw new CliException(ExitCode.USAGE, "the backup is of device " + set.getKey() + ", not of device "
                    + dev.instance() + ". Nothing was sent.");
        }
        Optional<SecretReference> ref = Passwords.reference(context, device, dev);
        Action start = ReinitCommand.request(context, dev, ReinitializedState.START_RESTORE, ref);
        Action end = ReinitCommand.request(context, dev, ReinitializedState.END_RESTORE, ref);
        Action abort = ReinitCommand.request(context, dev, ReinitializedState.ABORT_RESTORE, ref);
        List<Action> writes = writes(context, dev, set.getValue());
        List<Request> plan = new ArrayList<>();
        plan.add(start);
        plan.addAll(writes);
        plan.add(end);
        if (gate.confirmPlan(plan) == SafetyGate.Result.DRY_RUN) {
            plan.forEach(r -> context.println("dry run, not sent: " + SafetyGate.describe(r)));
            return ExitCode.SUCCESS.code();
        }
        Map<PropertyIdentifier, BACnetValue> identity = Backups.identity(context, dev);
        long prepare = Backups.seconds(identity.get(PropertyIdentifier.RESTORE_PREPARATION_TIME));
        long complete = Backups.seconds(identity.get(PropertyIdentifier.RESTORE_COMPLETION_TIME));
        Passwords.Source password = () -> Passwords.read(context, ref, dev);
        Backups.Procedure proc = new Backups.Procedure(context, gate, dev, password, () -> { }, Optional.empty(),
                Optional.of(abort));
        List<String> notes = new ArrayList<>();
        proc.run(() -> {
            send(context, gate, proc, dev, start, end, set.getValue(), prepare, notes);
        });
        notes.forEach(n -> context.note("note: " + n));
        String state = "unknown";
        try {
            proc.waitState(Backups.IDLE, Backups.RESTORE_FAILURE, complete);
            state = Backups.state(Backups.IDLE);
        } catch (CliException e) {
            context.note("warning: after end-restore, " + e.getMessage());
            state = "not idle";
        }
        ObjectIdentifier d = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        Optional<BACnetValue> last;
        try {
            last = Reads.batch(context, dev, List.of(Reads.ref(d, PropertyIdentifier.LAST_RESTORE_TIME))).get(0).value();
        } catch (BACnetException e) {
            last = Optional.empty(); // the restore is done: only this detail is missing
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("dir", in.toString());
            List<Object> files = new ArrayList<>();
            set.getValue().forEach(i -> files.add(Values.object(i.object())));
            doc.put("files", files);
            doc.put("state", state);
            doc.put("lastRestoreTime", last.map(Values::json).orElse(null));
            doc.put("notes", notes);
            context.println(Json.write(doc, true));
        } else {
            context.println("restore of device " + dev.instance() + " from " + Text.oneLine(in.toString()) + ": "
                    + set.getValue().size() + " files written, device " + state
                    + last.map(v -> ", Last_Restore_Time " + Values.plain(v)).orElse(""));
        }
        return state.equals("not idle") ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }
}
