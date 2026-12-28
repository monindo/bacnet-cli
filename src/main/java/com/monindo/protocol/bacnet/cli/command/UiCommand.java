package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.BuildInfo;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.RootCommand;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.SharedClient;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.ui.UiServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet ui}: the web explorer, on a loopback address of this computer. */
@Command(name = "ui", description = "Do the work of the other commands in a web browser on this computer: find "
        + "devices, read, watch, write, commission, compare and simulate. Each change of a device asks for a "
        + "confirmation in the page. Listens on a loopback address only. Runs until Ctrl+C.")
public final class UiCommand extends BaseCommand {

    @Option(names = "--listen", paramLabel = "ADDRESS:PORT", description = "The loopback address and the TCP port "
            + "of the page. Default: 127.0.0.1 and a free port. Other computers cannot connect: use an SSH tunnel.")
    private String listen;

    @Option(names = "--serve-config", paramLabel = "FILE", description = "A configuration of 'bacnet serve' that the "
            + "page can check and run. Repeat it for each one. The page runs no other configuration.")
    private List<Path> serve = new ArrayList<>();

    @Option(names = "--duration", paramLabel = "DURATION", converter = DurationConverter.class,
            description = "Stop after this time, 1s to 30d. Default: run until Ctrl+C.")
    private Duration duration;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public UiCommand(Context context) {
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
    public Integer call() throws IOException, InterruptedException {
        if (context.options().dryRun() || context.options().yes()) {
            throw new CliException(ExitCode.USAGE, "--yes and --dry-run do not apply to ui: the page asks before "
                    + "each change");
        }
        if (duration != null && !Durations.within(duration, Limits.MIN_SIM_DURATION, Limits.MAX_SIM_DURATION)) {
            throw new CliException(ExitCode.USAGE, "--duration: must be 1s to 30d");
        }
        InetSocketAddress address = address();
        Session session = context.session();
        List<Path> configurations = new ArrayList<>();
        for (Path c : serve) {
            Path file = context.host().directory().resolve(c).toAbsolutePath().normalize();
            if (!Files.isRegularFile(file)) {
                throw new CliException(ExitCode.USAGE, "--serve-config: no file " + file);
            }
            configurations.add(file);
        }
        // The commands of the page use the site of the start, whatever the default site becomes.
        List<String> globals = new ArrayList<>();
        session.profile().ifPresent(p -> globals.add("--site=" + p.name()));
        McpCommand.globals(context.options()).stream().filter(g -> g.contains("=") && !g.startsWith("--site=")
                && !g.startsWith("--timeout=") && !g.startsWith("--retries=")).forEach(globals::add);
        if (context.options().readOnly()) {
            globals.add("--read-only");
        }
        SharedClient shared = new SharedClient();
        Host host = context.host().withoutTerminal().sharing(shared);
        UiServer.Runner runner = (r, out, err) -> {
            Host h = host.withShutdown(r.stops()).withProgress(r.progress()).forRequester("ui", r.confirmer());
            return Main.run(r.args().toArray(String[]::new), new PrintWriter(out, true),
                    new PrintWriter(err, true), false, r.workspace().map(h::withWorkspace).orElse(h));
        };
        RootCommand o = context.options();
        UiServer.Info info = new UiServer.Info(session.profile().map(SiteProfile::name).orElse(null),
                session.readOnlyReason().orElse(null), BuildInfo.load().cli(), globals, new UiServer.Settings(o.timeout(),
                o.retries(), o.refresh(), o.anomalyReports(), o.verbose()), client(session),
                session.dirs().state().resolve("ui"), configurations, shared::restart);
        UiServer server;
        try {
            server = UiServer.start(address, runner, info, context.host().clock(), context::trace);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "ui: cannot listen on " + Text.oneLine(listen == null
                    ? "127.0.0.1" : listen) + ": " + Text.oneLine(String.valueOf(e.getMessage())));
        }
        CountDownLatch stop = new CountDownLatch(1);
        Runnable unhook = context.host().onShutdown("bacnet-ui-stop", () -> {
            stop.countDown();
            server.close();
            shared.close();
        });
        try {
            context.println(server.url().toString());
            context.note("ui: open the address above in a browser of this computer. It holds the key of this "
                    + "session: do not share it. " + (info.readOnly() == null ? "Each change asks for your "
                    + "confirmation in the page." : "Changes are refused, because " + info.readOnly() + ".")
                    + " Stop with Ctrl+C.");
            if (duration == null) {
                stop.await();
            } else if (!stop.await(duration.toMillis(), TimeUnit.MILLISECONDS)) {
                context.trace("the duration of " + Durations.format(duration) + " is over");
            }
        } finally {
            unhook.run();
            server.close();
            shared.close();
        }
        return ExitCode.SUCCESS.code();
    }

    /** The local address of the client, or {@code null} when the options and the site choose none. */
    private static InetSocketAddress client(Session session) {
        try {
            NetworkSettings n = session.network();
            return n.bind().map(b -> new InetSocketAddress(b, n.port())).orElse(null);
        } catch (CliException e) {
            return null; // each command tells it
        }
    }

    private InetSocketAddress address() {
        if (listen == null) {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        }
        Addresses.HostPort hp = Addresses.literalWithPort(listen, "--listen");
        if (!hp.address().isLoopbackAddress()) {
            throw new CliException(ExitCode.USAGE, "--listen: the explorer listens on a loopback address only, "
                    + "such as 127.0.0.1:8080. To use it from another computer, use an SSH tunnel");
        }
        return new InetSocketAddress(hp.address(), hp.port().orElse(0));
    }
}
