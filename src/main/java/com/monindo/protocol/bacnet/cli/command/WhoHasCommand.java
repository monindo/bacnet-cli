package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet who-has}: the devices that have an object, by its name or its identifier. */
@Command(name = "who-has", description = "Find the devices that have an object, by its name or its identifier: send "
        + "a Who-Has and list the answers.")
public final class WhoHasCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/who-has/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "NAME|OBJECT",
            description = "The Object_Name, or the object identifier (analog-input,1, ai:1, AI1).")
    private String target;

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to collect the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public WhoHasCommand(Context context) {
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
        OutputFormat format = context.format("who-has", OUTPUTS);
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        Session session = context.session();
        ObjectNames.ObjectRef ref = ObjectNames.parse(target);
        List<ObjectLocation> found = new ArrayList<>(session.await(ref instanceof ObjectNames.ObjectRef.Id id
                ? session.client().whoHas(id.id(), window)
                : session.client().whoHas(((ObjectNames.ObjectRef.Name) ref).name(), window), window));
        found.sort(Comparator.comparingInt((ObjectLocation l) -> l.device().instance())
                .thenComparing(l -> Values.object(l.object())));
        if (found.size() > Limits.DEVICES) {
            found = found.subList(0, Limits.DEVICES);
        }
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (ObjectLocation l : found) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", l.device().instance());
                m.put("address", SiteCache.address(l.address()));
                m.put("object", Values.object(l.object()));
                m.put("name", l.objectName());
                list.add(m);
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("answers", list);
            context.println(Json.write(doc, true));
        } else {
            Table t = new Table("DEVICE", "ADDRESS", "OBJECT", "NAME");
            for (ObjectLocation l : found) {
                t.row(l.device().instance(), l.address(), Values.object(l.object()), l.objectName());
            }
            context.print(t.render());
        }
        if (found.isEmpty()) {
            context.diagnostic("bacnet: no device answered the Who-Has");
            return ExitCode.NO_ANSWER.code();
        }
        return ExitCode.SUCCESS.code();
    }
}
