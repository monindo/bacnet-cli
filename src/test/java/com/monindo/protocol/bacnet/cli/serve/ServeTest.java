package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.server.BACnetServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code serve} on UDP loopback, read and written by the CLI in the same process: the values of the sources, the
 * Reliability of their failures, both locks of a write, the {@code on-write} programs, standard input and the reload.
 */
class ServeTest {

    private static final ObjectIdentifier AI1 = new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1);
    private static final ObjectIdentifier AI2 = new ObjectIdentifier(ObjectType.ANALOG_INPUT, 2);

    @TempDir
    Path dir;
    private int servePort;
    private final List<String> lines = new ArrayList<>();

    @BeforeEach
    void ports() throws IOException {
        assumeFalse(System.getProperty("os.name", "").startsWith("Windows"), "the scripts are POSIX shell");
        servePort = TestPorts.udp();
    }

    private Path script(String name, String body) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"));
        return p;
    }

    private NetworkSettings loopback(int port) {
        return new NetworkSettings(Optional.of(InetAddress.getLoopbackAddress()), port,
                Optional.of(InetAddress.getLoopbackAddress()), OptionalInt.of(port + 1), Optional.empty(),
                Optional.empty(), Optional.empty(), Duration.ofSeconds(1), 0, false);
    }

    private Serve start(ServeConfig config, InputStream stdin) throws HubAbsentException {
        return Serve.start(config, Network.udp(), loopback(servePort), Map.of("PATH", "/usr/bin:/bin"), stdin,
                line -> {
                    synchronized (lines) {
                        lines.add(line);
                    }
                }, false);
    }

    private String output() {
        synchronized (lines) {
            return String.join("\n", lines) + "\n";
        }
    }

    /** The CLI as a client on loopback, from another port. */
    private CliRun cli(String... args) throws IOException {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port", String.valueOf(TestPorts.udp()),
                "--broadcast", "127.0.0.1:" + servePort, "--timeout", "2s", "--retries", "0", "--output", "table"));
        all.addAll(List.of(args));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.resolve("config").toString(), "BACNET_STATE_DIR",
                dir.resolve("state").toString()), dir.resolve("home"), "Linux", q -> Optional.empty(), Network.udp(),
                Clock.systemUTC());
        int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true), false,
                host);
        return new CliRun(code, out.toString(), err.toString());
    }

    private String at() {
        return "127.0.0.1:" + servePort;
    }

    private ServeConfig config(String yaml) {
        return ServeConfigReader.parse(yaml, dir.resolve("serve.yaml"));
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    @Test
    void aScriptValueIsReadAndItsFailureIsAFault() throws Exception {
        Path temp = script("temp.sh", "echo 21.5");
        Path fail = script("fail.sh", "echo 'sensor offline' >&2; exit 3");
        Path flaky = script("flaky.sh", "if [ -f " + dir.resolve("down") + " ]; then exit 1; fi; echo 7");
        Files.writeString(dir.resolve("level.txt"), "120");
        try (Serve serve = start(config("""
                device: {instance: 260001, name: Boiler room, location: Basement}
                objects:
                  - {id: "analog-input,1", name: Supply, units: degrees-celsius, source: {exec: [%s], every: 1s}}
                  - {id: "analog-input,2", name: Return, source: {exec: [%s], every: 1s}}
                  - {id: "analog-input,3", name: Level, min: 0, max: 100, source: {file: level.txt, every: 1s}}
                  - {id: "analog-input,4", name: Flaky, source: {exec: [%s], every: 1s}}
                  - {id: "analog-input,5", name: Ramp, min: 10, max: 20, source: {generator: ramp, every: 1s}}
                  - {id: "multi-state-value,1", name: Mode, states: [Off, Heat], source: {static: Heat}}
                  - {id: "trend-log,1", name: Supply log, log: {object: "analog-input,1", every: 1s, buffer: 10}}
                """.formatted(temp, fail, flaky)), InputStream.nullInputStream())) {
            BACnetServer server = serve.serverOf(260001).orElseThrow();
            assertThat(eventually(() -> output().contains("analog-input,2: unreliable-other"))).as(output()).isTrue();
            assertThat(eventually(() -> output().contains("analog-input,3: over-range"))).as(output()).isTrue();
            assertThat(eventually(() -> server.presentValue(AI1).equals(new BACnetValue.Real(21.5f)))).isTrue();
            CliRun read = cli("read", at(), "ai:1", "pv", "reliability", "sf");
            assertThat(read.code()).as(read.err()).isZero();
            assertThat(read.out()).contains("21.5 degrees-celsius", "no-fault-detected", "normal");
            read = cli("read", at(), "ai:2", "reliability", "sf");
            assertThat(read.out()).contains("unreliable-other", "fault");
            read = cli("read", at(), "msv:1", "pv");
            assertThat(read.out()).contains("Heat");
            read = cli("read", at(), "device,260001", "model-name", "location");
            assertThat(read.out()).contains("bacnet serve", "Basement");
            Files.writeString(dir.resolve("down"), "");
            assertThat(eventually(() -> output().contains("analog-input,4: unreliable-other"))).isTrue();
            Files.delete(dir.resolve("down"));
            assertThat(eventually(() -> output().contains("analog-input,4: no-fault-detected"))).isTrue();
            assertThat(server.presentValue(AI2)).as("a failure keeps the last value").isEqualTo(new BACnetValue.Real(0));
            assertThat(eventually(() -> server.presentValue(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 5))
                    instanceof BACnetValue.Real r && r.value() > 10)).isTrue();
            String metrics = serve.metrics();
            assertThat(metrics).contains("bacnet_serve_up 1\n", "# TYPE bacnet_server_requests_served_total counter",
                    "bacnet_server_objects{device=\"260001\"}", "bacnet_serve_objects_in_fault{device=\"260001\"} 2");
        }
        assertThat(output()).startsWith("start: bind 127.0.0.1, port " + servePort)
                .contains("mode: device 260001\n", "device 260001: 7 objects, 6 sources, 0 writable, 0 on-write "
                        + "programs, 1 trend logs\n", "writes: refused: no object is writable\n")
                .endsWith("stopped\n");
    }

    @Test
    void aWriteNeedsBothLocksAndRunsItsProgram() throws Exception {
        Path valve = script("valve.sh", "cat > " + dir.resolve("last.json") + "; echo \"$BACNET_OBJECT=$BACNET_VALUE@"
                + "$BACNET_PRIORITY from $BACNET_SOURCE\" >> " + dir.resolve("writes.log"));
        Path jam = script("jam.sh", "echo 'actuator jammed' >&2; exit 1");
        Files.createDirectories(dir.resolve("state"));
        try (Serve serve = start(config("""
                device: {instance: 260002, name: Plant}
                objects:
                  - {id: "binary-output,1", name: Valve, writable: true, priorities: [8], on-write: {exec: [%s]}}
                  - {id: "binary-output,2", name: Pump, writable: true, on-write: {exec: [%s]}}
                  - {id: "binary-output,3", name: Fan, writable: true, on-write: {exec: [%s], on-failure: keep}}
                  - {id: "analog-value,1", name: Setpoint, writable: true, min: 10, max: 30, value: 20}
                  - {id: "analog-value,2", name: Fixed, value: 1}
                writes: {allow-from: [127.0.0.1]}
                state-dir: state
                """.formatted(valve, jam, jam)), InputStream.nullInputStream())) {
            BACnetServer server = serve.serverOf(260002).orElseThrow();
            CliRun w = cli("write", at(), "bo:1", "active", "--priority", "8", "--yes");
            assertThat(w.code()).as(w.err()).isZero();
            assertThat(Files.readString(dir.resolve("writes.log"))).isEqualTo(
                    "binary-output,1=active@8 from 127.0.0.1\n");
            assertThat(Files.readString(dir.resolve("last.json"))).contains("\"device\":260002",
                    "\"object\":\"binary-output,1\"", "\"value\":{\"type\":\"enumerated\",\"value\":1}",
                    "\"priority\":8", "\"source\":\"127.0.0.1\"");
            w = cli("write", at(), "bo:1", "inactive", "--priority", "5", "--yes");
            assertThat(w.code()).as("the priority is not in the list").isEqualTo(4);
            assertThat(w.err()).contains("write-access-denied");
            w = cli("write", at(), "av:2", "5", "--yes");
            assertThat(w.code()).as("not writable").isEqualTo(4);
            w = cli("write", at(), "bo:1", "x", "--property", "description", "--yes");
            assertThat(w.code()).as("Present_Value only").isEqualTo(4);
            w = cli("write", at(), "av:1", "40", "--priority", "8", "--yes");
            assertThat(w.code()).as("out of range").isEqualTo(4);
            w = cli("write", at(), "av:1", "25", "--priority", "8", "--yes");
            assertThat(w.code()).as(w.err()).isZero();
            w = cli("write", at(), "bo:2", "active", "--priority", "8", "--yes");
            assertThat(w.code()).isEqualTo(4);
            assertThat(w.err()).contains("operational-problem");
            assertThat(server.presentValue(new ObjectIdentifier(ObjectType.BINARY_OUTPUT, 2)))
                    .as("a refused write applies nothing").isEqualTo(new BACnetValue.Enumerated(0));
            CliRun r = cli("read", at(), "bo:2", "reliability");
            assertThat(r.out()).contains("unreliable-other");
            w = cli("write", at(), "bo:3", "active", "--priority", "8", "--yes");
            assertThat(w.code()).as("on-failure: keep").isZero();
            assertThat(server.presentValue(new ObjectIdentifier(ObjectType.BINARY_OUTPUT, 3)))
                    .isEqualTo(new BACnetValue.Enumerated(1));
            w = cli("relinquish", at(), "bo:1", "--priority", "8", "--yes");
            assertThat(w.code()).as(w.err()).isZero();
            assertThat(Files.readString(dir.resolve("writes.log"))).endsWith("binary-output,1=null@8 from 127.0.0.1\n");
            assertThat(serve.metrics()).contains("bacnet_serve_on_write_runs_total 4",
                    "bacnet_serve_on_write_failures_total 2");
        }
        assertThat(output()).contains("writes: permitted from 127.0.0.1, to the writable objects only\n",
                "state: " + dir.resolve("state").toAbsolutePath(),
                "on-write: device 260002, binary-output,2: the program ended with status 1: actuator jammed; the "
                        + "write is refused", "the write is kept");
        assertThat(Files.list(dir.resolve("state")).toList()).isNotEmpty();
    }

    @Test
    void writesAreRefusedWithoutAllowFrom() throws Exception {
        try (Serve serve = start(config("""
                device: {instance: 260003, name: Plant}
                objects:
                  - {id: "analog-value,1", name: Setpoint, writable: true}
                """), InputStream.nullInputStream())) {
            CliRun w = cli("write", at(), "av:1", "25", "--priority", "8", "--yes");
            assertThat(w.code()).isEqualTo(4);
            assertThat(w.err()).contains("write-access-denied");
        }
        assertThat(output()).contains("writes: refused: writes.allow-from is empty\n");
    }

    @Test
    void standardInputGivesValues() throws Exception {
        String input = String.join("\n", "{\"object\":\"analog-input,1\",\"value\":3.25}",
                "{\"object\":\"Door\",\"value\":\"open\"}", "", "not json", "{\"object\":\"analog-input,1\",\"x\":1}",
                "{\"device\":\"x\",\"object\":\"analog-input,1\"}", "{\"value\":1}", "{\"object\":\"analog-input,9\"}",
                "{\"object\":\"analog-input,2\",\"value\":1}", "{\"object\":\"analog-input,1\",\"reliability\":12}",
                "{\"object\":\"ai:1\",\"value\":1}", "x".repeat(70_000), "{\"device\":260004,\"object\":\"ai:1\","
                        + "\"value\":4}") + "\n";
        try (Serve serve = start(config("""
                device: {instance: 260004, name: Plant}
                limits: {stdin-lines-per-second: 1000}
                objects:
                  - {id: "analog-input,1", name: Flow, source: {stdin: true}}
                  - {id: "binary-input,1", name: Door, active-text: Open, inactive-text: Shut, source: {stdin: true}}
                  - {id: "analog-input,2", name: Other, source: {static: 0}}
                """), new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)))) {
            assertThat(eventually(() -> output().contains("stdin: end of input"))).as(output()).isTrue();
            BACnetServer server = serve.serverOf(260004).orElseThrow();
            assertThat(server.presentValue(AI1)).isEqualTo(new BACnetValue.Real(4));
            assertThat(server.presentValue(new ObjectIdentifier(ObjectType.BINARY_INPUT, 1)))
                    .isEqualTo(new BACnetValue.Enumerated(1));
            assertThat(serve.metrics()).contains("bacnet_serve_stdin_lines_total 13",
                    "bacnet_serve_stdin_refused_total 7");
        }
        assertThat(output()).contains("stdin: line 4 is refused: not a JSON object",
                "stdin: line 5 is refused: unknown key 'x'", "stdin: line 6 is refused: 'device' is not a device",
                "stdin: line 7 is refused: give 'object'", "stdin: line 8 is refused: device 260004 has no object "
                        + "'analog-input,9' with a stdin source", "line 9 is refused", "analog-input,1: "
                        + "communication-failure", "analog-input,1: no-fault-detected", "line 12 is refused: the line "
                        + "is longer than");
    }

    @Test
    void extraLinesOverTheRateAreDropped() throws Exception {
        StringBuilder input = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            input.append("{\"object\":\"analog-input,1\",\"value\":").append(i).append("}\n");
        }
        try (Serve serve = start(config("""
                device: {instance: 260005, name: Plant}
                limits: {stdin-lines-per-second: 5}
                objects:
                  - {id: "analog-input,1", name: Flow, source: {stdin: true}}
                """), new ByteArrayInputStream(input.toString().getBytes(StandardCharsets.UTF_8)))) {
            assertThat(eventually(() -> output().contains("stdin: end of input"))).isTrue();
            assertThat(serve.metrics()).contains("bacnet_serve_stdin_dropped_total 15");
        }
        assertThat(output()).contains("stdin: more than 5 lines in one second; the extra lines are dropped");
    }

    @Test
    void aReloadSwapsTheChangedObjectsOnly() throws Exception {
        String first = """
                device: {instance: 260006, name: Plant}
                objects:
                  - {id: "analog-input,1", name: Kept, source: {static: 1}}
                  - {id: "analog-input,2", name: Changed, source: {static: 2}}
                  - {id: "analog-input,3", name: Removed, source: {static: 3}}
                """;
        try (Serve serve = start(config(first), InputStream.nullInputStream())) {
            BACnetServer server = serve.serverOf(260006).orElseThrow();
            server.updatePresentValue(AI1, new BACnetValue.Real(11));
            assertThat(serve.reload(config(first))).isEqualTo(Serve.Reload.UNCHANGED);
            Serve.Reload r = serve.reload(config("""
                    device: {instance: 260006, name: Plant}
                    objects:
                      - {id: "analog-input,1", name: Kept, source: {static: 1}}
                      - {id: "analog-input,2", name: Changed, source: {static: 22}}
                      - {id: "analog-input,4", name: Added, source: {static: 4}}
                      - {id: "analog-value,1", name: New value, writable: true}
                    writes: {allow-from: [192.0.2.1]}
                    """));
            assertThat(r).isEqualTo(Serve.Reload.DONE);
            assertThat(server.presentValue(AI1)).as("kept with its value").isEqualTo(new BACnetValue.Real(11));
            assertThat(server.presentValue(AI2)).isEqualTo(new BACnetValue.Real(22));
            assertThat(serve.objects(260006)).contains(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 4))
                    .doesNotContain(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 3));
            assertThat(serve.config().allowFrom()).hasSize(1);
            assertThat(serve.reload(config(first.replace("name: Plant", "name: Other"))))
                    .isEqualTo(Serve.Reload.RESTART_NEEDED);
            assertThat(serve.reload(config(first + "limits: {scripts: 2}\n"))).isEqualTo(Serve.Reload.RESTART_NEEDED);
            assertThat(serve.reload(config(first + "network: {port: 47999}\n")))
                    .isEqualTo(Serve.Reload.RESTART_NEEDED);
            assertThat(serve.metrics()).contains("bacnet_serve_reloads_total 1",
                    "bacnet_serve_reload_failures_total 3");
        }
        assertThat(output()).contains("reload: no change", "reload: done: 2 objects removed or changed, 3 objects "
                + "added or changed; writes: permitted from 192.0.2.1", "reload: refused: device 260006 changed",
                "reload: refused: limits changed", "reload: refused: the network changed");
    }

    @Test
    void aGatewayServesEachDeviceBehindIt() throws Exception {
        try (Serve serve = start(config("""
                gateway: {instance: 260100, name: Gateway, network: 1, virtual-network: 2601}
                devices:
                  - device: {instance: 260101, name: A}
                    objects:
                      - {id: "analog-input,1", name: X, source: {static: 5}}
                  - device: {instance: 260102, name: B}
                    objects:
                      - {id: "analog-input,1", name: X, source: {static: 6}}
                """), InputStream.nullInputStream())) {
            CliRun r = cli("read", at(), "--network", "2601", "--mac", "03F806", "ai:1", "pv");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.out()).contains("6");
            assertThat(serve.metrics()).contains("{device=\"260100\"}", "{device=\"260101\"}");
            assertThat(serve.reload(config("""
                    gateway: {instance: 260100, name: Gateway, network: 1, virtual-network: 2601}
                    devices:
                      - device: {instance: 260101, name: A}
                        objects:
                          - {id: "analog-input,1", name: X, source: {static: 5}}
                    """))).isEqualTo(Serve.Reload.RESTART_NEEDED);
        }
        assertThat(output()).contains("mode: gateway 260100 on network 1, devices on virtual network 2601",
                "reload: refused: the list of devices changed");
    }

    @Test
    void theRuleOfBacnetScOpensNothingOnBacnetIp() throws Exception {
        try (Serve serve = start(config("""
                gateway: {instance: 260100, name: Gateway, network: 1, virtual-network: 2601}
                writes: {allow-secure-connect: true}
                devices:
                  - device: {instance: 260101, name: A}
                    objects:
                      - {id: "analog-value,1", name: X, value: 5, writable: true}
                """), InputStream.nullInputStream())) {
            assertThat(serve.config().allowSecureConnect()).isTrue();
            CliRun r = cli("write", at(), "--network", "2601", "--mac", "03F805", "av:1", "6", "--priority", "16",
                    "--yes");
            assertThat(r.code()).as(r.err()).isEqualTo(4);
            assertThat(r.err()).contains("write-access-denied");
        }
        assertThat(output()).contains("writes: refused: writes.allow-from is empty");
    }

    @Test
    void theStartFailsCleanlyWhenThePortIsTaken() throws Exception {
        try (DatagramSocket taken = new DatagramSocket(servePort, InetAddress.getLoopbackAddress())) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> start(config("""
                    device: {instance: 260007, name: Plant}
                    objects:
                      - {id: "analog-input,1", name: X}
                    """), InputStream.nullInputStream()))
                    .isInstanceOf(com.monindo.protocol.bacnet.cli.CliException.class);
        }
        assertThat(output()).endsWith("stopped\n");
    }

    @Test
    void writesOfThePropertiesOfALogStayRefused() throws Exception {
        try (Serve serve = start(config("""
                device: {instance: 260008, name: Plant}
                objects:
                  - {id: "analog-value,1", name: X, writable: true}
                  - {id: "trend-log,1", name: L, log: {object: "analog-value,1", every: 1s}}
                writes: {allow-from: [127.0.0.1]}
                """), InputStream.nullInputStream())) {
            CliRun w = cli("write", at(), "trend-log,1", "false", "--property", "enable", "--yes");
            assertThat(w.code()).isEqualTo(4);
            CliRun r = cli("read", at(), "trend-log,1", "enable");
            assertThat(r.out()).contains("true");
            assertThat(serve.serverOf(260008)).isPresent();
        }
    }
}
