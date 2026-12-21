package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.monindo.protocol.bacnet.kb.Kb;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The CLI as a separate process: the self-contained jar. The system property {@code bacnet.cli.command} gives the
 * command that starts it, for example {@code java -jar target/bacnet-cli-0.1.4-SNAPSHOT-all.jar}; without it, the test
 * is skipped. The checks cover what only a process shows: the resources of the jar, the YAML and EDE files, two
 * processes on loopback, the shutdown hook on SIGTERM, and the standard input and output of {@code mcp}.
 */
class BinaryTest {

    private static final long TIMEOUT_SECONDS = 60;

    private static List<String> command() {
        String command = System.getProperty("bacnet.cli.command", "").strip();
        assumeFalse(command.isEmpty(), "no bacnet.cli.command: the CLI is not tested as a process");
        return Arrays.asList(command.split("\\s+"));
    }

    @TempDir
    Path dir;

    private ProcessBuilder builder(String... args) {
        List<String> line = new ArrayList<>(command());
        line.addAll(List.of(args));
        ProcessBuilder b = new ProcessBuilder(line).directory(Kb.basedir().toFile());
        b.environment().put("BACNET_CONFIG_DIR", dir.resolve("config").toString());
        b.environment().put("BACNET_STATE_DIR", dir.resolve("state").toString());
        b.environment().remove("BACNET_SITE");
        b.environment().remove("BACNET_READ_ONLY");
        return b;
    }

    private CliRun process(String... args) throws IOException, InterruptedException {
        Process p = builder(args).redirectInput(ProcessBuilder.Redirect.PIPE).start();
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        byte[] err = p.getErrorStream().readAllBytes();
        assertThat(p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the process ends").isTrue();
        return new CliRun(p.exitValue(), new String(out, StandardCharsets.UTF_8),
                new String(err, StandardCharsets.UTF_8));
    }

    @Test
    void describeGivesTheSameCommandTree() throws IOException, InterruptedException {
        CliRun binary = process("describe");
        assertThat(binary.code()).isZero();
        assertThat(binary.out().replace("\r\n", "\n")).isEqualTo(CliRun.of("describe").out().replace("\r\n", "\n"));
    }

    @Test
    void versionIsJsonOnAPipe() throws IOException, InterruptedException {
        CliRun binary = process("version");
        assertThat(binary.code()).isZero();
        assertThat(binary.out()).contains("\"schema\": \"bacnet-cli/version/1\"",
                "\"cli\": \"" + BuildInfo.load().cli() + "\"");
    }

    @Test
    void aUsageErrorExitsWithTwo() throws IOException, InterruptedException {
        CliRun binary = process("--no-such-option");
        assertThat(binary.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(binary.out()).isEmpty();
        assertThat(binary.err()).contains("Unknown option: '--no-such-option'");
    }

    @Test
    void siteProfilesAreWrittenAndRead() throws IOException, InterruptedException {
        CliRun add = process("--bind", "127.0.0.1", "--port", "47809", "site", "add", "lab", "--default-priority", "12");
        assertThat(add.code()).as(add.err()).isZero();
        CliRun show = process("site", "show", "lab");
        assertThat(show.code()).as(show.err()).isZero();
        assertThat(show.out()).contains("\"bind\": \"127.0.0.1\"", "\"port\": 47809", "\"defaultPriority\": 12");
        assertThat(process("site", "add", "lab").code()).isEqualTo(ExitCode.USAGE.code());
    }

    @Test
    void anEdeSetIsCheckedAndSimulatedThenReadOnLoopback() throws Exception {
        command();
        Path ede = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            assertThat(site.run("ede", "export", "6001", "--dir", ede.toString(), "--prefix", "Plant").code())
                    .isZero();
        }
        CliRun check = process("ede", "check", ede.toString(), "Plant");
        assertThat(check.code()).as(check.err()).isZero();
        assertThat(check.out()).contains("\"result\": \"clean\"", "\"points\": 5");

        // Loopback has no broadcast address on every system: the broadcasts of each side go to the port of the other.
        int simPort = freePort();
        int cliPort = freePort();
        Process sim = builder("--bind", "127.0.0.1", "--port", String.valueOf(simPort), "--broadcast",
                "127.0.0.1:" + cliPort, "sim", "--ede", ede.toString(), "--prefix", "Plant", "--device", "6001",
                "--duration", "60s").start();
        sim.getOutputStream().close();
        StringBuffer out = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var in = sim.inputReader(StandardCharsets.UTF_8)) {
                in.lines().forEach(l -> out.append(l).append('\n'));
            } catch (IOException e) {
                out.append("read failed: ").append(e);
            }
        });
        try {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!out.toString().contains("running:") && sim.isAlive() && System.nanoTime() < end) {
                Thread.sleep(50);
            }
            assertThat(out.toString()).contains("start: bind 127.0.0.1, port " + simPort
                    + ", broadcast 127.0.0.1, broadcast port " + cliPort, "running:").doesNotContain("failed");
            CliRun discover = process("--bind", "127.0.0.1", "--port", String.valueOf(cliPort), "--broadcast",
                    "127.0.0.1:" + simPort, "discover", "--wait", "2s");
            assertThat(discover.code()).as(discover.err()).isZero();
            assertThat(discover.out()).contains("\"instance\": 6001");
            CliRun read = process("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "read",
                    "127.0.0.1:" + simPort, "ai:1", "pv", "units");
            assertThat(read.code()).as(read.err()).isZero();
            assertThat(read.out()).contains("\"bacnet-cli/read/1\"", "{\"type\":\"real\"", "\"value\":62}");
            CliRun table = process("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "--output", "table",
                    "read", "127.0.0.1:" + simPort, "ai:1", "units");
            assertThat(table.code()).as(table.err()).isZero();
            assertThat(table.out()).as("the names of the enumerations are in the binary").contains("degrees-celsius");
        } finally {
            sim.toHandle().destroy(); // SIGTERM; Process.destroy() would also close the pipes
            assertThat(sim.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            reader.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        }
        assertThat(out.toString()).as("the shutdown hook closes the simulation on SIGTERM; exit " + sim.exitValue())
                .endsWith("stopped\n");
    }

    @Test
    void aServeFileIsCheckedServedWrittenAndReloaded() throws Exception {
        command();
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "the scripts of the test are sh scripts");
        Path conf = dir.resolve("serve");
        Files.createDirectories(conf);
        Path sensor = conf.resolve("sensor.sh");
        Files.writeString(sensor, "#!/bin/sh\necho 21.5\n");
        Path fan = conf.resolve("fan.sh");
        Files.writeString(fan, "#!/bin/sh\necho \"$BACNET_VALUE $BACNET_PRIORITY\" > \"$(dirname \"$0\")/fan.txt\"\n");
        for (Path script : List.of(sensor, fan)) {
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        }
        String yaml = """
                device: {instance: 4100, name: Server room}
                writes: {allow-from: [127.0.0.1]}
                objects:
                  - {id: "analog-input,1", name: Inlet, units: degrees-celsius, source: {exec: [./sensor.sh], every: 1s}}
                  - {id: "analog-output,1", name: Fan, writable: true, priorities: [8], on-write: {exec: [./fan.sh]}}
                """;
        Path file = conf.resolve("serve.yaml");
        Files.writeString(file, yaml);

        CliRun check = process("serve", file.toString(), "--check");
        assertThat(check.code()).as(check.err()).isZero();
        assertThat(check.out()).contains("\"schema\": \"bacnet-cli/serve-check/1\"", "\"result\": \"ok\"");

        int servePort = freePort();
        int cliPort = freePort();
        Process serve = builder("--bind", "127.0.0.1", "--port", String.valueOf(servePort), "--broadcast",
                "127.0.0.1:" + cliPort, "serve", file.toString(), "--duration", "60s").start();
        serve.getOutputStream().close();
        StringBuffer out = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var in = serve.inputReader(StandardCharsets.UTF_8)) {
                in.lines().forEach(l -> out.append(l).append('\n'));
            } catch (IOException e) {
                out.append("read failed: ").append(e);
            }
        });
        try {
            waitFor(serve, out, "running:");
            assertThat(out.toString()).contains("device 4100: 2 objects, 1 sources, 1 writable, 1 on-write programs",
                    "writes: permitted from 127.0.0.1", "reload: on SIGHUP");
            String at = "127.0.0.1:" + servePort;
            CliRun read = readUntil(at, "ai:1", "21.5");
            assertThat(read.out()).contains("21.5");
            CliRun write = process("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "--yes", "write", at,
                    "ao:1", "55", "--priority", "8");
            assertThat(write.code()).as(write.err()).isZero();
            assertThat(Files.readString(conf.resolve("fan.txt")).strip()).as("a REAL is written as a decimal number").isEqualTo("55.0 8");

            Files.writeString(file, yaml + "  - {id: \"analog-value,1\", name: Setpoint, value: 20}\n");
            Process hup = new ProcessBuilder("kill", "-HUP", String.valueOf(serve.pid())).start();
            assertThat(hup.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            waitFor(serve, out, "reload: done");
            assertThat(out.toString()).contains("reload: SIGHUP", "reload: done: 0 objects removed or changed, 1 objects");
        } finally {
            serve.toHandle().destroy(); // SIGTERM
            assertThat(serve.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            reader.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        }
        assertThat(out.toString()).as("the shutdown hook closes serve on SIGTERM; exit " + serve.exitValue())
                .endsWith("stopped\n");
    }

    @Test
    void mcpAnswersAnAgentOnStandardInputAndOutputAndStopsAtItsEnd() throws Exception {
        command();
        Path ede = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            assertThat(site.run("ede", "export", "6001", "--dir", ede.toString(), "--prefix", "Plant").code())
                    .isZero();
        }
        int simPort = freePort();
        Process sim = builder("--bind", "127.0.0.1", "--port", String.valueOf(simPort), "sim", "--ede",
                ede.toString(), "--prefix", "Plant", "--device", "6001", "--duration", "60s").start();
        sim.getOutputStream().close();
        StringBuffer simOut = new StringBuffer();
        Thread simReader = Thread.ofVirtual().start(() -> {
            try (var in = sim.inputReader(StandardCharsets.UTF_8)) {
                in.lines().forEach(l -> simOut.append(l).append('\n'));
            } catch (IOException e) {
                simOut.append("read failed: ").append(e);
            }
        });
        Process mcp = builder("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "mcp")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var toServer = new PrintWriter(mcp.getOutputStream(), true, StandardCharsets.UTF_8);
                var fromServer = new BufferedReader(new InputStreamReader(mcp.getInputStream(),
                        StandardCharsets.US_ASCII))) {
            waitFor(sim, simOut, "running:");
            toServer.println("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
                    + "\"2025-11-25\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}");
            assertThat(fromServer.readLine()).contains("\"protocolVersion\":\"2025-11-25\"", "\"name\":\"bacnet\"");
            toServer.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
            toServer.println("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            assertThat(fromServer.readLine()).contains("\"name\":\"read\"", "\"readOnlyHint\":true")
                    .doesNotContain("\"name\":\"write\"");
            toServer.println("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"read\","
                    + "\"arguments\":{\"device\":\"127.0.0.1:" + simPort + "\",\"object\":\"ai:1\","
                    + "\"properties\":[\"pv\",\"units\"]}}}");
            String read = fromServer.readLine();
            assertThat(read).contains("\"id\":3", "\"isError\":false", "bacnet-cli/read/1", "\"value\":62");
            assertThat(read.chars().allMatch(c -> c >= 0x20 && c <= 0x7e)).as("ASCII only").isTrue();
            toServer.close(); // the end of standard input stops the server
            assertThat(mcp.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("mcp stops at the end of its input")
                    .isTrue();
            assertThat(mcp.exitValue()).isZero();
        } finally {
            mcp.destroyForcibly();
            sim.toHandle().destroy();
            assertThat(sim.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            simReader.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        }
    }

    @Test
    void theExplorerServesItsPageFromTheJarAndStopsOnSigterm() throws Exception {
        command();
        Process ui = builder("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "ui").start();
        ui.getOutputStream().close();
        StringBuffer out = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var in = ui.inputReader(StandardCharsets.UTF_8)) {
                in.lines().forEach(l -> out.append(l).append('\n'));
            } catch (IOException e) {
                out.append("read failed: ").append(e);
            }
        });
        int port;
        try {
            waitFor(ui, out, "token=");
            URI url = URI.create(out.toString().lines().filter(l -> l.startsWith("http://")).findFirst()
                    .orElseThrow());
            assertThat(url.getHost()).isEqualTo("127.0.0.1");
            port = url.getPort();
            HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
            HttpResponse<String> open = http.send(HttpRequest.newBuilder(url).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(open.statusCode()).isEqualTo(303);
            String cookie = open.headers().firstValue("set-cookie").orElseThrow().split(";", 2)[0];
            for (String[] page : new String[][] {{"/", "text/html"}, {"/app.js", "javascript"},
                    {"/app.css", "text/css"}}) {
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(url.resolve(page[0]))
                        .header("Cookie", cookie).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(r.statusCode()).as(page[0]).isEqualTo(200);
                assertThat(r.headers().firstValue("content-type").orElse("")).as(page[0]).contains(page[1]);
                assertThat(r.body()).as("%s comes from the jar", page[0]).isNotBlank();
            }
        } finally {
            ui.toHandle().destroy(); // SIGTERM
            assertThat(ui.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            reader.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        }
        assertThatThrownBy(() -> new Socket(InetAddress.getLoopbackAddress(), port).close())
                .as("the shutdown hook closes the explorer on SIGTERM").isInstanceOf(IOException.class);
    }

    @Test
    void aHubWritesItsLastEventOnSigterm() throws Exception {
        command();
        Path certs = dir.resolve("certs");
        CliRun cert = process("sc", "cert", certs.toString(), "hub=127.0.0.1");
        assertThat(cert.code()).as(cert.err()).isZero();
        Process hub = builder("sc", "hub", "--listen", "127.0.0.1:0", "--ca", certs.resolve("ca.pem").toString(),
                certs.resolve("hub.pem").toString(), certs.resolve("hub-key.pem").toString()).start();
        hub.getOutputStream().close();
        StringBuffer out = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var in = hub.inputReader(StandardCharsets.UTF_8)) {
                in.lines().forEach(l -> out.append(l).append('\n'));
            } catch (IOException e) {
                out.append("read failed: ").append(e);
            }
        });
        try {
            waitFor(hub, out, "started");
        } finally {
            hub.toHandle().destroy(); // SIGTERM
            assertThat(hub.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            reader.join(TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        }
        assertThat(out.toString()).as("the shutdown hook waits for the last event of the hub").contains("stopped");
    }

    private static void waitFor(Process p, StringBuffer out, String text) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!out.toString().contains(text) && p.isAlive() && System.nanoTime() < end) {
            Thread.sleep(50);
        }
        assertThat(out.toString()).contains(text);
    }

    private CliRun readUntil(String address, String object, String value) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        CliRun r;
        do {
            r = process("--bind", "127.0.0.1", "--port", String.valueOf(freePort()), "read", address, object, "pv");
            if (r.code() == 0 && r.out().contains(value)) {
                return r;
            }
            Thread.sleep(200);
        } while (System.nanoTime() < end);
        return r;
    }

    @Test
    void theSkillsAreInTheBinary() throws IOException, InterruptedException {
        CliRun list = process("skills", "list");
        assertThat(list.code()).as(list.err()).isZero();
        assertThat(list.out()).contains("\"name\": \"bacnet-cli\"", "\"name\": \"bacnet-troubleshoot\"",
                "\"name\": \"bacnet-serve\"", "\"name\": \"bacnet-survey\"", "\"name\": \"bacnet-commissioning\"",
                "\"name\": \"bacnet-ede\"", "\"name\": \"bacnet-report-anomaly\"");
        Path target = dir.resolve("skills");
        CliRun install = process("skills", "install", "--dir", target.toString());
        assertThat(install.code()).as(install.err()).isZero();
        assertThat(Files.readString(target.resolve("bacnet-cli/SKILL.md")))
                .contains("bacnet-cli-version: \"" + BuildInfo.load().cli() + "\"");
        assertThat(target.resolve("bacnet-troubleshoot/LICENSE")).isRegularFile();
    }

    private static int freePort() throws IOException {
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }
}
