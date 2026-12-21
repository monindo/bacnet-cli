package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.BuildInfo;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.RootCommand;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.mcp.McpServer;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.safety.AgentGate;
import com.monindo.protocol.bacnet.cli.safety.Confirmer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code bacnet mcp}: the tools of the CLI for an AI agent, with the Model Context Protocol on standard input and
 * output. Each tool call runs one command with the global options of {@code mcp} and the JSON output; a read tool
 * also with {@code --read-only}. The write tools come only with {@code --allow-write}, for the objects and priorities
 * of the {@code mcp.writable} list of the site profile.
 */
@Command(name = "mcp", description = "Serve the tools of the CLI to an AI agent with the Model Context Protocol "
        + "(MCP), on standard input and output. The tools are read-only, unless --allow-write is given. Stops when "
        + "standard input closes.")
public final class McpCommand extends BaseCommand {

    @Option(names = "--allow-write", description = "Also serve the tools write and relinquish. They change only the "
            + "objects, at the priorities, that the mcp.writable list of the site profile names; any other change is "
            + "refused. Needs a site profile that is not read-only.")
    private boolean allowWrite;

    @Option(names = "--validate-each-write", description = "With --allow-write: the person confirms each write in "
            + "the agent's application (MCP elicitation) before it is sent. A client that cannot ask cannot write.")
    private boolean validateEachWrite;

    /** The most characters of the output of one command of a tool call. */
    public static final int MAX_OUTPUT_CHARS = 64 << 20;
    /** The most characters of the error output of one command of a tool call. */
    public static final int MAX_ERROR_CHARS = 64 * 1024;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public McpCommand(Context context) {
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
        Session session = context.session();
        String site = session.profile().map(SiteProfile::name).orElse(null);
        Optional<McpServer.Writes> writes = writes(session);
        Path files = session.dirs().state().resolve("mcp");
        List<String> globals = globals(context.options());
        Host host = context.host().withoutTerminal();
        McpServer.Runner runner = new McpServer.Runner() {
            @Override
            public McpServer.Outcome run(List<String> args) {
                return command(globals, args, host);
            }

            @Override
            public McpServer.Outcome change(List<String> args, Confirmer confirmer) {
                return command(globals, args, host.forAgent("mcp", confirmer));
            }
        };
        McpServer server = new McpServer(context.host().stdin(), context::println, runner, context::trace,
                BuildInfo.load().cli(), files, context.host().clock(), writes);
        context.note("mcp: ready: " + (writes.isEmpty() ? "read-only tools" : "read tools, and write tools for "
                + writes.get().allowed() + (writes.get().confirmEach() ? "; the person confirms each write"
                : "; the list of the profile is the only gate")) + ", on standard input and output"
                + (site == null ? "" : ", site " + site) + "; protocol " + McpServer.VERSION + " and "
                + McpServer.LEGACY);
        server.run();
        context.note("mcp: standard input closed");
        return 0;
    }

    private static McpServer.Outcome command(List<String> globals, List<String> args, Host host) {
        Capture out = new Capture(MAX_OUTPUT_CHARS);
        Capture err = new Capture(MAX_ERROR_CHARS);
        List<String> all = new ArrayList<>(globals);
        all.addAll(args);
        int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true),
                false, host);
        return new McpServer.Outcome(code, out.toString(), err.toString(), out.overflow());
    }

    /**
     * The write tools that the options and the site profile allow.
     *
     * @throws CliException with {@link ExitCode#USAGE} when --allow-write cannot be used
     */
    private Optional<McpServer.Writes> writes(Session session) {
        if (validateEachWrite && !allowWrite) {
            throw new CliException(ExitCode.USAGE, "--validate-each-write goes with --allow-write");
        }
        if (!allowWrite) {
            return Optional.empty();
        }
        if (context.options().dryRun() || context.options().yes()) {
            throw new CliException(ExitCode.USAGE, "--allow-write: --yes and --dry-run do not apply to mcp");
        }
        Optional<SiteProfile> profile = session.profile();
        if (profile.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--allow-write needs a site profile (--site) whose mcp.writable "
                    + "list names the objects and priorities that an agent may write");
        }
        Optional<String> lock = session.readOnlyReason();
        if (lock.isPresent()) {
            throw new CliException(ExitCode.USAGE, "--allow-write: the changes are refused, because " + lock.get());
        }
        AgentGate gate = AgentGate.of(profile.get());
        if (gate.grants().isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--allow-write: the site profile '" + profile.get().name()
                    + "' has no mcp.writable list: add the objects and priorities that an agent may write");
        }
        List<String> allowed = gate.grants().stream().map(AgentGate.Grant::describe).toList();
        String text = allowed.size() <= 20 ? String.join("; ", allowed)
                : String.join("; ", allowed.subList(0, 20)) + "; and " + (allowed.size() - 20) + " more objects of "
                        + "the site profile";
        return Optional.of(new McpServer.Writes(text, validateEachWrite));
    }

    /** The global options of {@code mcp} that each tool call keeps. */
    static List<String> globals(RootCommand r) {
        List<String> g = new ArrayList<>();
        add(g, "--site", r.site());
        add(g, "--bind", r.bind());
        add(g, "--port", r.port());
        add(g, "--broadcast", r.broadcast());
        add(g, "--bbmd", r.bbmd());
        add(g, "--ttl", r.ttl());
        add(g, "--sc-profile", r.scProfile());
        add(g, "--timeout", r.timeout());
        add(g, "--retries", r.retries());
        if (r.refresh()) {
            g.add("--refresh");
        }
        if (r.anomalyReports()) {
            g.add("--anomaly-reports");
        }
        if (r.verbose()) {
            g.add("--verbose");
        }
        return g;
    }

    private static void add(List<String> g, String option, Object value) {
        if (value != null) {
            g.add(option + "=" + value);
        }
    }

    /** Keeps what a command writes, up to a limit; beyond it, the text is cut and {@link #overflow()} is true. */
    static final class Capture extends Writer {
        private final StringBuilder sb = new StringBuilder();
        private final int max;
        private boolean overflow;

        Capture(int max) {
            this.max = max;
        }

        @Override
        public synchronized void write(char[] cbuf, int off, int len) {
            int room = max - sb.length();
            if (len > room) {
                overflow = true;
            }
            sb.append(cbuf, off, Math.max(0, Math.min(len, room)));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        synchronized boolean overflow() {
            return overflow;
        }

        @Override
        public synchronized String toString() {
            return sb.toString();
        }
    }
}
