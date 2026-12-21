package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet ping}: reads the name of a device several times, and shows the times and the losses. */
@Command(name = "ping", description = "Read the Object_Name of a device several times, and show the minimum, "
        + "average and maximum time of an answer, and the losses.")
public final class PingCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/ping/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--count", paramLabel = "N", description = "The number of reads, 1 to 10000. Default: 4.")
    private int count = 4;

    @Option(names = "--interval", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "The time between the start of two reads, 0s to 60s. Default: 1s.")
    private Duration interval = Duration.ofSeconds(1);

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public PingCommand(Context context) {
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
        OutputFormat format = context.format("ping", OUTPUTS);
        if (count < 1 || count > Limits.MAX_PINGS) {
            throw new CliException(ExitCode.USAGE, "--count: must be 1 to " + Limits.MAX_PINGS);
        }
        if (!Durations.within(interval, Duration.ZERO, Duration.ofSeconds(60))) {
            throw new CliException(ExitCode.USAGE, "--interval: must be 0s to 60s");
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        List<Long> times = new ArrayList<>();
        BACnetException first = null;
        for (int i = 0; i < count; i++) {
            long start = System.nanoTime();
            try {
                session.await(session.client().readProperty(dev, dev.objectIdentifier(),
                        PropertyIdentifier.OBJECT_NAME));
                long micros = (System.nanoTime() - start) / 1000;
                times.add(micros);
                if (format == OutputFormat.TABLE) {
                    context.println("answer from device " + dev.instance() + ": " + ms(micros));
                }
            } catch (BACnetException e) {
                if (first == null) {
                    first = e;
                }
                if (format == OutputFormat.TABLE) {
                    context.println("no answer from device " + dev.instance() + ": " + Text.oneLine(e.getMessage()));
                }
            }
            if (i < count - 1) {
                pause(start);
            }
        }
        int lost = count - times.size();
        long min = times.stream().mapToLong(Long::longValue).min().orElse(0);
        long max = times.stream().mapToLong(Long::longValue).max().orElse(0);
        long avg = times.isEmpty() ? 0 : (long) times.stream().mapToLong(Long::longValue).average().orElse(0);
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("sent", count);
            doc.put("answered", times.size());
            doc.put("minMicros", times.isEmpty() ? null : min);
            doc.put("averageMicros", times.isEmpty() ? null : avg);
            doc.put("maxMicros", times.isEmpty() ? null : max);
            context.println(Json.write(doc, true));
        } else {
            context.println(count + " sent, " + times.size() + " answered, " + lost + " lost"
                    + (times.isEmpty() ? "" : "; min " + ms(min) + ", average " + ms(avg) + ", max " + ms(max)));
        }
        if (first != null && times.isEmpty()) {
            throw first;
        }
        return lost == 0 ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    private static String ms(long micros) {
        return String.format(Locale.ROOT, "%.1f ms", micros / 1000.0);
    }

    /** Waits until the interval after {@code start} ends, on a timer of the runtime. */
    private void pause(long start) throws InterruptedException {
        long left = interval.toNanos() - (System.nanoTime() - start);
        if (left <= 0) {
            return;
        }
        try {
            CompletableFuture.runAsync(() -> { }, CompletableFuture.delayedExecutor(left, TimeUnit.NANOSECONDS))
                    .get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }
}
