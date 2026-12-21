package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet snapshot}: every property of every object of some devices, in one file. */
@Command(name = "snapshot", description = "Read every property of every object of some devices, and write them as "
        + "one JSON document. 'bacnet diff' compares two of them, and 'bacnet sim --from' simulates the devices.")
public final class SnapshotCommand extends BaseCommand {

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.JSON);

    @Parameters(paramLabel = "DEVICE", arity = "0..*",
            description = "The devices: instances (1001), @Name, aliases of the site, or addresses.")
    private List<String> devices = new ArrayList<>();

    @Option(names = "--all", description = "Every device that answers a discovery.")
    private boolean all;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "With --all: how long to wait for the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    @Option(names = "--file", paramLabel = "PATH",
            description = "Write the document to this file instead of the standard output.")
    private Path file;

    @Option(names = "--force", description = "With --file: replace the file if it exists.")
    private boolean force;

    @Option(names = "--max-objects", paramLabel = "N",
            description = "The most objects of one device, 1 to 100000. Default: 10000.")
    private Integer maxObjects;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public SnapshotCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return Snapshot.SCHEMA;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        context.format("snapshot", OUTPUTS);
        int max = maxObjects == null ? Limits.OBJECTS : maxObjects;
        if (max < 1 || max > Limits.MAX_OBJECTS) {
            throw new CliException(ExitCode.USAGE, "--max-objects: must be 1 to " + Limits.MAX_OBJECTS);
        }
        if (force && file == null) {
            throw new CliException(ExitCode.USAGE, "--force goes with --file");
        }
        List<DeviceIdentifier> targets = Targets.of(context, devices, all, wait, "snapshot");
        Snapshot s = Snapshots.take(context, targets, max);
        String text = s.toJson();
        if (file == null) {
            context.println(text);
        } else {
            Path path = context.host().directory().resolve(file);
            FileTransfer.writeLocal(path, (text + "\n").getBytes(StandardCharsets.UTF_8), force);
            int objects = s.devices().stream().mapToInt(d -> d.objects().size()).sum();
            context.note("wrote " + path + ": " + s.devices().size() + " devices, " + objects + " objects");
        }
        return Snapshots.partial(s) ? ExitCode.PARTIAL.code() : ExitCode.SUCCESS.code();
    }
}
