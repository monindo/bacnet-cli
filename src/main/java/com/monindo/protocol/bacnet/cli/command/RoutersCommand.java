package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.RouterAnnouncement;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet routers}: the routers to other networks, and the number of the local network. */
@Command(name = "routers", description = "Find the routers to other networks (Who-Is-Router-To-Network) and the "
        + "number of the local network. Warns when two routers reach the same network.")
public final class RoutersCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/routers/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Option(names = "--wait", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "How long to wait for the answers, 1s to 60s. Default: 3s.")
    private Duration wait;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public RoutersCommand(Context context) {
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
        OutputFormat format = context.format("routers", OUTPUTS);
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        Session session = context.session();
        context.note("Who-Is-Router-To-Network and What-Is-Network-Number, waiting " + Durations.format(window)
                + " for the answers");
        CompletionStage<List<RouterAnnouncement>> routers = session.client().discoverRouters(window);
        CompletionStage<Optional<NetworkNumber>> number = session.client().discoverNetworkNumber(window);
        List<RouterAnnouncement> found = new ArrayList<>(session.await(routers, window));
        Optional<NetworkNumber> local = session.await(number, window);
        found.sort(Comparator.comparing(r -> r.router().toString()));
        Map<Integer, Set<BACnetAddress>> reach = new TreeMap<>();
        for (RouterAnnouncement r : found) {
            for (int n : r.networks()) {
                reach.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(r.router());
            }
        }
        List<String> warnings = new ArrayList<>();
        reach.forEach((n, via) -> {
            if (via.size() > 1) {
                warnings.add("network " + n + " is reached through " + via.size() + " routers: "
                        + via.stream().map(Object::toString).collect(Collectors.joining(", ")));
            }
        });
        warnings.forEach(w -> context.note("warning: " + w));
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (RouterAnnouncement r : found) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("address", SiteCache.address(r.router()));
                m.put("networks", List.copyOf(r.networks()));
                list.add(m);
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("localNetwork", local.map(n -> (Object) n.number()).orElse(null));
            doc.put("localNetworkConfigured", local.map(n -> (Object) n.configured()).orElse(null));
            doc.put("routers", list);
            doc.put("warnings", warnings);
            context.println(Json.write(doc, true));
            return ExitCode.SUCCESS.code();
        }
        context.println("local network: " + local.map(n -> n.number() + (n.configured() ? " (configured)"
                : " (learned)")).orElse("no answer"));
        Table t = new Table("ROUTER", "NETWORKS");
        for (RouterAnnouncement r : found) {
            t.row(r.router(), r.networks().stream().map(String::valueOf).collect(Collectors.joining(" ")));
        }
        context.print(t.render());
        return ExitCode.SUCCESS.code();
    }
}
