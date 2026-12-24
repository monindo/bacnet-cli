package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.cli.safety.Confirmer;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.server.WritePolicy;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/**
 * A site in memory for the tests of the network commands: one device (instance {@value #DEVICE}, MAC 01) with an
 * analog input, an analog output, a binary output and a multi-state value, on an {@link InMemoryNetwork}. Each run of
 * the CLI gets its own link on the same network, and its own config and state directories under a temporary
 * directory.
 */
public final class TestSite implements AutoCloseable {

    /** The instance of the device. */
    public static final int DEVICE = 6001;

    private final InMemoryNetwork network = new InMemoryNetwork();
    private final List<BACnetServer> servers = new ArrayList<>();
    private final List<ScriptedDevice> scripted = new ArrayList<>();
    private final AtomicInteger macs = new AtomicInteger(100);
    private final Path dir;
    private final Map<String, String> env = new HashMap<>();
    private Confirmer confirmer = question -> Optional.empty();
    private Path workingDirectory;
    private final List<String> questions = new ArrayList<>();
    private boolean realNetwork;

    /**
     * Starts the site.
     *
     * @param dir a temporary directory for the config and the state of the CLI
     */
    public TestSite(Path dir) throws BACnetTransportException {
        this(dir, true);
    }

    private TestSite(Path dir, boolean device) throws BACnetTransportException {
        this.dir = dir;
        env.put("BACNET_CONFIG_DIR", dir.resolve("config").toString());
        env.put("BACNET_STATE_DIR", dir.resolve("state").toString());
        if (device) {
            addDevice(DEVICE, (byte) 1, "Boiler room");
        }
    }

    /**
     * A site without a device.
     *
     * @param dir a temporary directory for the config and the state of the CLI
     * @return the site
     */
    public static TestSite empty(Path dir) throws BACnetTransportException {
        return new TestSite(dir, false);
    }

    /**
     * Adds a device with the four objects.
     *
     * @param instance the device instance
     * @param mac the MAC address on the network
     * @param name the name of the device
     * @return the server
     */
    public BACnetServer addDevice(int instance, byte mac, String name) throws BACnetTransportException {
        return addDevice(instance, mac, name, b -> b);
    }

    /**
     * Adds a device with the four objects and more.
     *
     * @param instance the device instance
     * @param mac the MAC address on the network
     * @param name the name of the device
     * @param config changes the builder of the server: policies, handlers
     * @param extra more objects
     * @return the server
     */
    public BACnetServer addDevice(int instance, byte mac, String name, UnaryOperator<BACnetServer.Builder> config,
            LocalObject... extra) throws BACnetTransportException {
        BACnetNode node = BACnetNode.builder().dataLink(network.link(new byte[] {mac}))
                .device(instance, name).vendor(999, "Example vendor").build();
        BACnetServer server = config.apply(BACnetServer.builder().node(node).writePolicy(WritePolicy.allowAll()))
                .build();
        for (LocalObject o : extra) {
            server.addObject(o);
        }
        server.addObject(LocalObject.analogInput(1, "Supply temperature").units(62).presentValue(21.5f).build());
        server.addObject(LocalObject.analogOutput(1, "Valve").units(98).build());
        server.addObject(LocalObject.binaryOutput(1, "Pump").texts("On", "Off").build());
        server.addObject(LocalObject.multiStateValue(1, "Mode", 3).stateText(List.of("Off", "Auto", "Manual"))
                .commandable().build());
        server.start();
        servers.add(server);
        return server;
    }

    /**
     * Adds a scripted device: a Schedule object, backup and restore.
     *
     * @param instance the device instance
     * @param mac the MAC address on the network
     * @return the device
     */
    public ScriptedDevice addScripted(int instance, byte mac) throws IOException {
        ScriptedDevice d = new ScriptedDevice(network, mac, instance);
        scripted.add(d);
        return d;
    }

    /** The first server. */
    public BACnetServer server() {
        return servers.get(0);
    }

    /** The directory of the site profiles. */
    public Path sites() throws IOException {
        return Files.createDirectories(dir.resolve("config").resolve("sites"));
    }

    /** The state directory. */
    public Path state() {
        return dir.resolve("state");
    }

    /** Sets an environment variable of the next runs. */
    public TestSite env(String name, String value) {
        env.put(name, value);
        return this;
    }

    /** Answers each confirmation question with this answer. */
    public TestSite answer(boolean yes) {
        confirmer = question -> {
            questions.add(question);
            return Optional.of(yes);
        };
        return this;
    }

    /** The confirmation questions asked so far. */
    public List<String> questions() {
        return questions;
    }

    /** Sets the working directory of the next runs. */
    public TestSite directory(Path workingDirectory) {
        this.workingDirectory = workingDirectory;
        return this;
    }

    /** Makes the next runs use the sockets of the computer (UDP, TLS) in place of the network in memory. */
    public TestSite realNetwork() {
        realNetwork = true;
        return this;
    }

    /** The home directory of the runs. */
    public Path home() {
        return dir.resolve("home");
    }

    /** The host of a run: the environment, the confirmer, a new link on the network. */
    public Host host() {
        Host h = Host.of(env, dir.resolve("home"), "Linux", confirmer, realNetwork ? Network.udp()
                : settings -> BACnetNode.builder().dataLink(network.link(new byte[] {(byte) macs.incrementAndGet()})),
                Clock.systemUTC());
        return workingDirectory == null ? h : h.inDirectory(workingDirectory);
    }

    /** Runs the CLI as a program reads it: JSON by default. */
    public CliRun run(String... args) {
        return run(false, args);
    }

    /** Runs the CLI as a person reads it on a terminal: tables by default. */
    public CliRun onTerminal(String... args) {
        return run(true, args);
    }

    /** Runs the CLI as a program reads it, without the short timeout and the retries of the other runs. */
    public CliRun runWithoutTimeouts(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(args, new PrintWriter(out, true), new PrintWriter(err, true), false, host());
        return new CliRun(code, out.toString(), err.toString());
    }

    private CliRun run(boolean terminal, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        List<String> all = new ArrayList<>(List.of("--timeout", "500ms", "--retries", "0"));
        all.addAll(List.of(args));
        int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true),
                terminal, host());
        return new CliRun(code, out.toString(), err.toString());
    }

    /**
     * A run in another thread, for a command that runs until its duration ends, such as {@code sim}.
     *
     * @param result the run, when it ends
     * @param out what the run has written to standard output so far
     */
    public record Running(CompletableFuture<CliRun> result, StringWriter out, Map<String, Runnable> hooks) {

        /** Stops the run as Ctrl+C does: runs the stop actions that the run registered, in their own threads. */
        public void interrupt() throws InterruptedException {
            List<Thread> threads = new ArrayList<>();
            synchronized (hooks) {
                hooks.forEach((name, action) -> threads.add(new Thread(action, name)));
            }
            threads.forEach(Thread::start);
            for (Thread t : threads) {
                t.join(30_000);
            }
        }

        /** Waits until standard output holds the text, at most 10 s. */
        public boolean waitFor(String text) throws InterruptedException {
            long end = System.nanoTime() + 10_000_000_000L;
            while (System.nanoTime() < end) {
                if (out.toString().contains(text) || result.isDone()) {
                    return out.toString().contains(text);
                }
                Thread.sleep(20);
            }
            return false;
        }

        /** The run, when it ends, at most 30 s. */
        public CliRun end() throws Exception {
            return result.get(30, TimeUnit.SECONDS);
        }
    }

    /** Starts the CLI in another thread, as a program reads it. */
    public Running start(String... args) {
        return start(new StringWriter(), args);
    }

    /** Starts the CLI in another thread, with the writer of its standard output. */
    public Running start(StringWriter out, String... args) {
        StringWriter err = new StringWriter();
        List<String> all = new ArrayList<>(List.of("--timeout", "500ms", "--retries", "0"));
        all.addAll(List.of(args));
        Map<String, Runnable> hooks = new LinkedHashMap<>();
        Host host = host().withShutdown((name, action) -> {
            synchronized (hooks) {
                hooks.put(name, action);
            }
            return () -> {
                synchronized (hooks) {
                    hooks.remove(name);
                }
            };
        });
        // A thread for each run: the shared pool is small, and a service holds its thread until its --duration ends.
        CompletableFuture<CliRun> result = CompletableFuture.supplyAsync(() -> {
            int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true),
                    false, host);
            return new CliRun(code, out.toString(), err.toString());
        }, r -> Thread.ofPlatform().daemon().name("cli-run").start(r));
        return new Running(result, out, hooks);
    }

    @Override
    public void close() {
        servers.forEach(BACnetServer::close);
        scripted.forEach(ScriptedDevice::close);
        network.close();
    }
}
