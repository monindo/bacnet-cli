package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.cli.safety.Confirmer;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the CLI takes from the computer it runs on: the environment variables, the home directory, the operating
 * system, the terminal that confirms a change, the network and the clock. {@link #system()} is the real computer;
 * tests give their own. Immutable.
 */
public final class Host {

    private final Map<String, String> env;
    private final Path home;
    private final String os;
    private final Confirmer confirmer;
    private final Network network;
    private final Clock clock;
    private final boolean shutdownHooks;
    private final Path directory;
    private final Path base;
    private final InputStream stdin;
    private final Shutdown shutdown;
    private final Optional<String> requester;
    private final boolean agentGate;
    private final Optional<SharedClient> shared;
    private final Progress progress;

    /** Where the CLI registers what to do when the process stops on SIGINT or SIGTERM. */
    @FunctionalInterface
    public interface Shutdown {

        /**
         * Registers an action.
         *
         * @param name the name of the thread that runs it
         * @param action the action; it must return soon
         * @return the registration, to remove when the command ends normally
         */
        Runnable register(String name, Runnable action);
    }

    /** Gets the progress of a long command, for a program that shows it. */
    @FunctionalInterface
    public interface Progress {

        /**
         * One step.
         *
         * @param what what the command counts, such as {@code device}
         * @param done the steps that ended
         * @param total all steps
         */
        void step(String what, int done, int total);
    }

    private static void noProgress(String what, int done, int total) {
        // The CLI shows no progress: its notes say what it does.
    }

    private Host(Map<String, String> env, Path home, String os, Confirmer confirmer, Network network, Clock clock,
            boolean shutdownHooks, Path directory, Path base, InputStream stdin, Shutdown shutdown,
            Optional<String> requester, boolean agentGate, Optional<SharedClient> shared, Progress progress) {
        this.progress = Objects.requireNonNull(progress, "progress");
        this.shared = Objects.requireNonNull(shared, "shared");
        this.shutdown = shutdown;
        this.requester = Objects.requireNonNull(requester, "requester");
        this.agentGate = agentGate;
        this.directory = Objects.requireNonNull(directory, "directory");
        this.base = Objects.requireNonNull(base, "base");
        this.stdin = Objects.requireNonNull(stdin, "stdin");
        this.env = Map.copyOf(env);
        this.home = Objects.requireNonNull(home, "home");
        this.os = Objects.requireNonNull(os, "os");
        this.confirmer = Objects.requireNonNull(confirmer, "confirmer");
        this.network = Objects.requireNonNull(network, "network");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.shutdownHooks = shutdownHooks;
    }

    /** The computer the process runs on: its environment, its terminal, BACnet over UDP and the system clock. */
    public static Host system() {
        return new Host(System.getenv(), Path.of(System.getProperty("user.home", ".")),
                System.getProperty("os.name", "unknown"), Confirmer.terminal(), Network.udp(), Clock.systemUTC(),
                true, Path.of("").toAbsolutePath(), Path.of("").toAbsolutePath(), System.in, Host::runtimeHook,
                Optional.empty(), false,
                Optional.empty(), Host::noProgress);
    }

    /**
     * A host for tests: no shutdown hook is registered.
     *
     * @param env the environment variables
     * @param home the home directory
     * @param os the name of the operating system, as {@code os.name} gives it
     * @param confirmer the answers to the confirmation questions
     * @param network the network of the clients and servers
     * @param clock the clock of the audit trail and the cache
     * @return the host
     */
    public static Host of(Map<String, String> env, Path home, String os, Confirmer confirmer, Network network,
            Clock clock) {
        return new Host(env, home, os, confirmer, network, clock, false, Path.of("").toAbsolutePath(),
                Path.of("").toAbsolutePath(), InputStream.nullInputStream(), (name, action) -> () -> { },
                Optional.empty(), false,
                Optional.empty(), Host::noProgress);
    }

    /**
     * The same host, with another working directory.
     *
     * @param dir the working directory, absolute
     * @return the host
     */
    public Host inDirectory(Path dir) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, dir.toAbsolutePath(),
                dir.toAbsolutePath(), stdin, shutdown, requester, agentGate, shared, progress);
    }

    /**
     * The same host, where a command reads and writes its files in another directory. The secrets that a site profile
     * names keep their directory: see {@link #secretsDirectory()}.
     *
     * @param dir the directory of the files, absolute
     * @return the host
     */
    public Host withWorkspace(Path dir) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, dir.toAbsolutePath(), base, stdin,
                shutdown, requester, agentGate, shared, progress);
    }

    /**
     * The same host, with another standard input.
     *
     * @param in the standard input
     * @return the host
     */
    public Host withStdin(InputStream in) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, directory, base, in, shutdown,
                requester, agentGate, shared, progress);
    }

    /**
     * The same host, with another place to register the stop actions. A test gives one to stop a command as Ctrl+C
     * does.
     *
     * @param registry where {@link #onShutdown} registers
     * @return the host
     */
    public Host withShutdown(Shutdown registry) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, directory, base, stdin,
                Objects.requireNonNull(registry, "registry"), requester, agentGate, shared, progress);
    }

    /**
     * The same computer without a terminal: no question is asked, and standard input is empty. The tool calls of
     * {@code mcp} run with it, because standard input carries the messages of the agent.
     *
     * @return the host
     */
    public Host withoutTerminal() {
        return new Host(env, home, os, question -> Optional.empty(), network, clock, shutdownHooks, directory, base,
                InputStream.nullInputStream(), shutdown, requester, agentGate, shared, progress);
    }

    /**
     * The same host, for the requests of an agent: the gate of the agents applies to each change (the
     * {@code mcp.writable} list of the site profile), the audit trail names the agent, and the confirmation comes
     * from the given confirmer, never from a terminal.
     *
     * @param via the name of the requester in the audit trail, such as {@code mcp}
     * @param confirmer the answers to the confirmation questions
     * @return the host
     */
    public Host forAgent(String via, Confirmer confirmer) {
        return new Host(env, home, os, Objects.requireNonNull(confirmer, "confirmer"), network, clock, shutdownHooks,
                directory, base, stdin, shutdown, Optional.of(via), true, shared, progress);
    }

    /**
     * The same host, for the requests of a person through another program of the CLI, such as the web explorer: the
     * audit trail names it, and the confirmation comes from the given confirmer, never from a terminal. The gate of
     * the agents does not apply.
     *
     * @param via the name of the requester in the audit trail, such as {@code ui}
     * @param confirmer the answers to the confirmation questions
     * @return the host
     */
    public Host forRequester(String via, Confirmer confirmer) {
        return new Host(env, home, os, Objects.requireNonNull(confirmer, "confirmer"), network, clock, shutdownHooks,
                directory, base, stdin, shutdown, Optional.of(via), false, shared, progress);
    }

    /**
     * The same host, for commands that run at the same time in this process: each one borrows the client.
     *
     * @param client the client; the caller closes it after the last command
     * @return the host
     */
    public Host sharing(SharedClient client) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, directory, base, stdin, shutdown,
                requester, agentGate, Optional.of(client), progress);
    }

    /**
     * The same host, for a program that shows the progress of a long command.
     *
     * @param to gets each step
     * @return the host
     */
    public Host withProgress(Progress to) {
        return new Host(env, home, os, confirmer, network, clock, shutdownHooks, directory, base, stdin, shutdown,
                requester, agentGate, shared, to);
    }

    /** Where a long command tells its progress. */
    public Progress progress() {
        return progress;
    }

    /** The client that the commands of this host share, or empty when each command opens its own. */
    Optional<SharedClient> sharedClient() {
        return shared;
    }

    /** The agent that sends the requests of this host, such as {@code mcp}, or empty for a person. */
    public Optional<String> agent() {
        return agentGate ? requester : Optional.empty();
    }

    /** The program that sends the requests of this host, such as {@code mcp} or {@code ui}, or empty for the CLI. */
    public Optional<String> requester() {
        return requester;
    }

    /** The standard input of the process; an empty stream for a test host unless {@link #withStdin} gave one. */
    public InputStream stdin() {
        return stdin;
    }

    /** The working directory of the process, absolute. */
    public Path directory() {
        return directory;
    }

    /** The directory of the relative paths of secrets: the working directory of the process, absolute. */
    public Path secretsDirectory() {
        return base;
    }

    /** The value of an environment variable, when it is set and not empty. */
    public Optional<String> env(String name) {
        String v = env.get(name);
        return v == null || v.isEmpty() ? Optional.empty() : Optional.of(v);
    }

    /** Every environment variable. */
    public Map<String, String> environment() {
        return env;
    }

    /** The home directory of the user. */
    public Path home() {
        return home;
    }

    /** Whether the operating system is macOS. */
    public boolean macOs() {
        return os.toLowerCase(Locale.ROOT).startsWith("mac");
    }

    /** Whether the operating system is Windows. */
    public boolean windows() {
        return os.toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** Asks a person to confirm a change. */
    public Confirmer confirmer() {
        return confirmer;
    }

    /** Builds the nodes of the clients and servers. */
    public Network network() {
        return network;
    }

    /** The clock. */
    public Clock clock() {
        return clock;
    }

    /**
     * Runs an action when the process stops on SIGINT or SIGTERM. The real computer registers a shutdown hook; a test
     * host registers nothing unless {@link #withShutdown} gave a registry.
     *
     * @param name the name of the thread
     * @param action what to do: close the client, flush the audit trail
     * @return the registration, to remove when the command ends normally
     */
    public Runnable onShutdown(String name, Runnable action) {
        return shutdown.register(name, action);
    }

    /**
     * Runs an action at each SIGHUP. Only the real computer registers it, and only where the system has SIGHUP.
     *
     * @param action the action; it must return soon
     * @return whether the handler is installed
     */
    public boolean onHangUp(Runnable action) {
        return shutdownHooks && HangUp.handle(action);
    }

    private static Runnable runtimeHook(String name, Runnable action) {
        Thread hook = new Thread(action, name);
        Runtime.getRuntime().addShutdownHook(hook);
        return () -> {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException e) {
                // The process is stopping: the hook runs.
            }
        };
    }
}
