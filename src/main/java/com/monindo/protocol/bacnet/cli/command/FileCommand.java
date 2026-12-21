package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet file}: the group of the commands that copy the content of File objects. */
@Command(name = "file", description = "Copy the content of a File object from a device, or to it.")
public final class FileCommand extends BaseCommand {

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public FileCommand(Context context) {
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
        throw new CliException(ExitCode.USAGE, "bacnet file needs a command: get or put");
    }

    static long maxSize(Long option) {
        long max = option == null ? Limits.FILE_BYTES : option;
        if (max < 1 || max > Limits.MAX_FILE_BYTES) {
            throw new CliException(ExitCode.USAGE, "--max-size: must be 1 to " + Limits.MAX_FILE_BYTES + " octets");
        }
        return max;
    }

    /** {@code bacnet file get}: reads a File object into a local file. */
    @Command(name = "get", description = "Read the content of a File object with AtomicReadFile into a local file. "
            + "A file with stream access gives its octets; a file with record access gives a JSON document with the "
            + "records in Base64.")
    public static final class Get extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/file-get/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "FILE-OBJECT", description = "The File object: file,1 or its name.")
        private String object;

        @Parameters(index = "2", paramLabel = "PATH", description = "The local file to write.")
        private Path path;

        @Option(names = "--force", description = "Replace the local file if it exists.")
        private boolean force;

        @Option(names = "--max-size", paramLabel = "OCTETS",
                description = "The largest file to read, 1 to 1073741824 octets. Default: 67108864 (64 MiB).")
        private Long maxSize;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Get(Context context) {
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
            OutputFormat format = context.format("file get", OUTPUTS);
            long max = maxSize(maxSize);
            DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
            ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, false);
            boolean record = FileTransfer.recordAccess(context, dev, o);
            Path target = context.host().directory().resolve(path);
            FileTransfer.Content content = FileTransfer.read(context, dev, o, record, max);
            FileTransfer.writeLocal(target, content.local(), force);
            if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("device", dev.instance());
                doc.put("object", Values.object(o));
                doc.put("access", record ? "record" : "stream");
                doc.put(content.unit(), content.size());
                doc.put("sha256", content.sha256());
                doc.put("path", target.toString());
                context.println(Json.write(doc, true));
            } else {
                context.println("read " + content.size() + " " + content.unit() + " of " + Values.object(o)
                        + " (" + (record ? "record" : "stream") + " access) into " + target);
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet file put}: writes a local file into a File object, after the safety rules. */
    @Command(name = "put", description = "Write a local file into a File object with AtomicWriteFile: the device "
            + "empties the file first, then gets the new content. Asks for confirmation; --dry-run shows the request "
            + "and sends nothing. The request goes to the audit trail.")
    public static final class Put extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/file-put/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

        @Parameters(index = "0", paramLabel = "DEVICE",
                description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
        private String device;

        @Parameters(index = "1", paramLabel = "FILE-OBJECT", description = "The File object: file,1 or its name.")
        private String object;

        @Parameters(index = "2", paramLabel = "PATH",
                description = "The local file: octets for stream access, the JSON document of 'bacnet file get' for "
                        + "record access.")
        private Path path;

        @Option(names = "--max-size", paramLabel = "OCTETS",
                description = "The largest file to write, 1 to 1073741824 octets. Default: 67108864 (64 MiB).")
        private Long maxSize;

        @Mixin
        private RemoteOptions remote;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Put(Context context) {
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
            SafetyGate gate = new SafetyGate(context, "file put");
            gate.checkAllowed();
            OutputFormat format = context.format("file put", OUTPUTS);
            long max = maxSize(maxSize);
            DeviceIdentifier dev = new Devices(context).resolve(device, true, remote.remote()).device();
            ObjectIdentifier o = new ObjectResolver(context).resolve(dev, object, true);
            boolean record = FileTransfer.recordAccess(context, dev, o);
            Path source = context.host().directory().resolve(path);
            FileTransfer.Content content = FileTransfer.readLocal(source, record, max);
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("access", record ? "record" : "stream");
            fields.put(content.unit(), content.size());
            fields.put("sha256", content.sha256());
            fields.put("path", source.toString());
            Action put = new Action(dev, Changes.address(context, dev), "atomic-write-file", Optional.of(o), fields,
                    "replace the content of " + Values.object(o) + " with " + content.size() + " " + content.unit());
            String[] note = new String[1];
            SafetyGate.Result result = gate.apply(List.of(put), a -> {
                context.trace("AtomicWriteFile " + SafetyGate.describe(a));
                note[0] = FileTransfer.write(context, dev, o, content);
            });
            if (note[0] != null) {
                context.note("note: " + note[0]);
            }
            Changes.writeActions(context, format, SCHEMA, List.of(put), result, Map.of());
            return ExitCode.SUCCESS.code();
        }
    }
}
