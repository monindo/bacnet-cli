package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

/** A {@code serve} on loopback, and the CLI as its client. */
final class ServeSite {

    private final Path dir;
    private final int port;
    private final int broadcastPort;
    /** The lines of {@code serve}. */
    final StringBuffer lines = new StringBuffer();
    /** The environment of {@code serve} and of the client. */
    final Map<String, String> environment;

    ServeSite(Path dir, Map<String, String> environment) throws IOException {
        this.dir = dir;
        this.environment = environment;
        this.port = TestPorts.udp();
        this.broadcastPort = TestPorts.udp();
    }

    ServeConfig config(String yaml) {
        return ServeConfigReader.parse(yaml, dir.resolve("serve.yaml"));
    }

    Serve start(String yaml) throws HubAbsentException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        return Serve.start(config(yaml), Network.udp(), new NetworkSettings(Optional.of(loopback), port,
                Optional.of(loopback), OptionalInt.of(broadcastPort), Optional.empty(), Optional.empty(),
                Optional.empty(), Duration.ofSeconds(1), 0, false), environment, InputStream.nullInputStream(),
                line -> lines.append(line).append('\n'), false);
    }

    /** The address of {@code serve}. */
    String at() {
        return "127.0.0.1:" + port;
    }

    /** Runs the CLI against {@code serve}, with every change confirmed. */
    CliRun cli(String... args) {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--broadcast", at(), "--timeout", "1s",
                "--retries", "0", "--yes"));
        all.addAll(List.of(args));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        all.addAll(0, List.of("--port", String.valueOf(TestPorts.udp())));
        Map<String, String> env = new java.util.HashMap<>(environment);
        env.put("BACNET_CONFIG_DIR", dir.resolve("config").toString());
        env.put("BACNET_STATE_DIR", dir.resolve("client-state").toString());
        Host host = Host.of(env, dir, "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true), false,
                host);
        return new CliRun(code, out.toString(), err.toString());
    }

    static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < end && !condition.getAsBoolean()) {
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }
}
