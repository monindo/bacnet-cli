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
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet backup}: the backup procedure of a device, into a directory. */
@Command(name = "backup", description = "Back up the configuration of a device into a directory: start-backup, wait "
        + "until the device is ready, read each of its Configuration_Files, then end-backup, also after a failure "
        + "and on Ctrl+C. Writes backup.json and one file for each File object. The password comes from the site "
        + "profile, the environment variable BACNET_DEVICE_PASSWORD or a prompt. Asks for confirmation; --dry-run "
        + "shows the requests and sends nothing.")
public final class BackupCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/backup/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--dir", paramLabel = "DIR", required = true,
            description = "The directory of the backup. It must be empty or not exist, unless --force is given.")
    private Path dir;

    @Option(names = "--force", description = "Write into a directory that holds files, and replace them.")
    private boolean force;

    @Option(names = "--max-size", paramLabel = "BYTES", description = "The largest backup, all files together, in "
            + "octets. Default: 67108864 (64 MiB). At most 1073741824.")
    private Long maxSize;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public BackupCommand(Context context) {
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
        SafetyGate gate = new SafetyGate(context, "backup");
        gate.checkAllowed();
        OutputFormat format = context.format("backup", OUTPUTS);
        long max = maxSize == null ? Backups.MAX_SIZE : maxSize;
        if (max < 1 || max > Limits.MAX_FILE_BYTES) {
            throw new CliException(ExitCode.USAGE, "--max-size: must be 1 to " + Limits.MAX_FILE_BYTES);
        }
        Path out = context.host().directory().resolve(dir);
        Backups.checkEmpty(out, force);
        DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
        Optional<SecretReference> ref = Passwords.reference(context, device, dev);
        Action start = ReinitCommand.request(context, dev, ReinitializedState.START_BACKUP, ref);
        Action end = ReinitCommand.request(context, dev, ReinitializedState.END_BACKUP, ref);
        Action read = new Action(dev, Changes.address(context, dev), "atomic-read-file", Optional.empty(),
                Map.of(), "read each configuration file");
        List<Request> plan = List.of(start, read, end);
        if (gate.confirmPlan(plan) == SafetyGate.Result.DRY_RUN) {
            plan.forEach(r -> context.println("dry run, not sent: " + SafetyGate.describe(r)));
            return ExitCode.SUCCESS.code();
        }
        Backups.Procedure proc = new Backups.Procedure(context, gate, plan, dev, ref, Optional.of(end),
                Optional.empty());
        Map<PropertyIdentifier, BACnetValue> identity = Backups.identity(context, dev);
        long prepare = Backups.seconds(identity.get(PropertyIdentifier.BACKUP_PREPARATION_TIME));
        List<Map<String, Object>> files = new ArrayList<>();
        proc.run(() -> {
            gate.send(start, plan, a -> ReinitCommand.send(context, dev, ReinitializedState.START_BACKUP, ref));
            proc.started();
            proc.waitState(Backups.PERFORMING_BACKUP, Backups.BACKUP_FAILURE, prepare);
            List<ObjectIdentifier> list = Backups.configurationFiles(context, dev);
            context.note("backup of device " + dev.instance() + ": " + list.size() + " configuration files");
            long total = 0;
            for (ObjectIdentifier f : list) {
                boolean record = FileTransfer.recordAccess(context, dev, f);
                FileTransfer.Content c = FileTransfer.read(context, dev, f, record, max - total);
                total += c.record() ? c.records().stream().mapToLong(r -> r.length).sum() : c.octets().length;
                byte[] bytes = c.record() ? FileTransfer.localRecords(c.records()) : c.octets();
                String name = Backups.fileName(f, record);
                FileTransfer.writeLocal(out.resolve(name), bytes, force);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("object", Values.object(f));
                m.put("access", record ? "record" : "stream");
                m.put("size", c.size());
                m.put("sha256", FileTransfer.sha256(bytes));
                m.put("file", name);
                files.add(m);
            }
        });
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schema", Backups.SCHEMA);
        manifest.put("device", dev.instance());
        manifest.put("time", Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString());
        for (PropertyIdentifier p : List.of(PropertyIdentifier.VENDOR_IDENTIFIER, PropertyIdentifier.DATABASE_REVISION)) {
            BACnetValue v = identity.get(p);
            manifest.put(Backups.key(p), v instanceof BACnetValue.Unsigned u ? u.value() : null);
        }
        for (PropertyIdentifier p : List.of(PropertyIdentifier.VENDOR_NAME, PropertyIdentifier.MODEL_NAME,
                PropertyIdentifier.FIRMWARE_REVISION, PropertyIdentifier.APPLICATION_SOFTWARE_VERSION)) {
            BACnetValue v = identity.get(p);
            manifest.put(Backups.key(p), v instanceof BACnetValue.CharacterString s ? s.text() : null);
        }
        manifest.put("files", files);
        FileTransfer.writeLocal(out.resolve(Backups.MANIFEST), (Json.write(manifest, true) + "\n")
                .getBytes(StandardCharsets.UTF_8), force);
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("dir", out.toString());
            doc.put("files", files);
            context.println(Json.write(doc, true));
        } else {
            for (Map<String, Object> f : files) {
                context.println(f.get("object") + ": " + f.get("size") + (f.get("access").equals("record")
                        ? " records" : " octets") + " -> " + Text.oneLine(out.resolve((String) f.get("file"))
                        .toString()));
            }
            context.println("backup of device " + dev.instance() + " in " + Text.oneLine(out.toString()) + ": "
                    + files.size() + " files");
        }
        return ExitCode.SUCCESS.code();
    }

    /** Checks that the directory of a backup can be used. Static for the tests. */
    static boolean holdsFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (var s = Files.list(dir)) {
            return s.findAny().isPresent();
        }
    }

    /** The objects that the Configuration_Files of a device names. */
    static List<ObjectIdentifier> files(PropertyResult r) {
        List<ObjectIdentifier> out = new ArrayList<>();
        if (r.value().isPresent()) {
            for (BACnetValue v : Values.elements(r.value().get())) {
                if (v instanceof BACnetValue.ObjectId o && o.value().type().equals(ObjectType.FILE)) {
                    out.add(o.value());
                }
            }
        }
        return out;
    }
}
