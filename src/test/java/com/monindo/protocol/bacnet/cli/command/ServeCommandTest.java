package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Golden;
import com.monindo.protocol.bacnet.cli.TestSite;
import java.io.IOException;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet serve}: the check, the options, the run on a link in memory, the metrics and the reload. */
class ServeCommandTest {

    @TempDir
    Path dir;
    private Path file;

    @BeforeEach
    void writeAConfiguration() throws IOException {
        assumeFalse(System.getProperty("os.name", "").startsWith("Windows"), "the scripts are POSIX shell");
        script("temp.sh", "echo 21.5");
        script("fail.sh", "echo 'sensor offline' >&2; exit 3");
        Files.writeString(dir.resolve("level.txt"), "42\n");
        file = dir.resolve("serve.yaml");
        Files.writeString(file, """
                device:
                  instance: 260001
                  name: Boiler room
                objects:
                  - id: analog-input,1
                    name: Supply temperature
                    units: degrees-celsius
                    source: {exec: [./temp.sh], every: 1s}
                  - id: analog-input,2
                    name: Return temperature
                    source: {exec: [./fail.sh]}
                  - id: analog-input,3
                    name: Tank level
                    source: {file: level.txt}
                  - id: analog-input,4
                    name: Ramp
                    source: {generator: ramp}
                  - id: multi-state-value,1
                    name: Mode
                    states: [Off, Heat, Cool]
                    source: {static: Cool}
                  - id: binary-output,1
                    name: Valve
                    writable: true
                writes:
                  allow-from: [192.0.2.10]
                """);
    }

    private void script(String name, String body) throws IOException {
        Path p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"));
    }

    private String stable(String out) {
        return out.replace(dir.toString(), "<dir>");
    }

    @Test
    void theCheckRunsEachSourceOnce() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            CliRun json = site.run("serve", file.toString(), "--check");
            assertThat(json.code()).as(json.err()).isEqualTo(6);
            Golden.check("serve-check.json", stable(json.out()));
            CliRun table = site.run("--output", "table", "serve", file.toString(), "--check");
            assertThat(table.code()).isEqualTo(6);
            assertThat(table.out()).contains("exec", "21.5", "Cool", "unreliable-other",
                    "the program ended with status 3: sensor offline", "not run");
            assertThat(table.err()).contains("1 devices, 6 objects, 5 sources, 1 faults; writes permitted from 1 "
                    + "addresses");
            Files.writeString(file, Files.readString(file).replace("./fail.sh", "./temp.sh").replace(
                    "allow-from: [192.0.2.10]", "allow-from: []"));
            CliRun clean = site.run("--output", "table", "serve", file.toString(), "--check");
            assertThat(clean.code()).as(clean.err()).isZero();
            assertThat(clean.err()).contains("0 faults; writes refused");
        }
    }

    @Test
    void wrongOptionsAreUsageErrors() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            String f = file.toString();
            assertThat(site.run("serve", dir.resolve("none.yaml").toString(), "--check").code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--check", "--duration", "1s").code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--check", "--watch-config").code()).isEqualTo(2);
            assertThat(site.run("--output", "json", "serve", f).code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--duration", "0s").code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--metrics", "192.0.2.1:9180").code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--metrics-allow-from", "192.0.2.1").code()).isEqualTo(2);
            assertThat(site.run("serve", f, "--metrics", "192.0.2.1:9180", "--metrics-allow-from", "192.0.2.0/33")
                    .code()).isEqualTo(2);
            CliRun noPort = site.run("serve", f, "--metrics", "127.0.0.1");
            assertThat(noPort.code()).isEqualTo(2);
            assertThat(noPort.err()).contains("give ADDRESS:PORT");
            try (ServerSocket taken = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                CliRun busy = site.run("serve", f, "--duration", "1s", "--metrics", "127.0.0.1:"
                        + taken.getLocalPort());
                assertThat(busy.code()).isEqualTo(2);
                assertThat(busy.err()).contains("cannot be bound");
                assertThat(busy.out()).endsWith("stopped\n");
            }
            Files.writeString(dir.resolve("bad.yaml"), "device: {instance: 1}\n");
            CliRun bad = site.run("serve", dir.resolve("bad.yaml").toString());
            assertThat(bad.code()).isEqualTo(2);
            assertThat(bad.err()).contains("bad.yaml:1:9: device: the key 'name' is missing");
        }
    }

    @Test
    void itRunsReportsAndServesTheMetrics() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running serve = site.start("serve", file.toString(), "--duration", "4s", "--metrics",
                    "127.0.0.1:0");
            assertThat(serve.waitFor("running:")).as(serve.out().toString()).isTrue();
            CliRun r = site.run("read", "260001", "ai:1", "pv");
            for (int i = 0; i < 50 && !r.out().contains("21.5"); i++) {
                Thread.sleep(100);
                r = site.run("read", "260001", "ai:1", "pv");
            }
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.out()).contains("21.5");
            Matcher m = Pattern.compile("metrics: (http://\\S+)").matcher(serve.out().toString());
            assertThat(m.find()).isTrue();
            HttpResponse<String> metrics = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create(m.group(1))).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(metrics.body()).contains("bacnet_serve_up 1", "bacnet_server_requests_served_total"
                    + "{device=\"260001\"}");
            CliRun end = serve.end();
            assertThat(end.code()).as(end.err()).isZero();
            assertThat(end.out()).contains("start: a link in memory", "mode: device 260001",
                    "device 260001: 6 objects, 5 sources, 1 writable, 0 on-write programs, 0 trend logs",
                    "writes: permitted from 192.0.2.10, to the writable objects only", "reload: off",
                    "source: device 260001, analog-input,2: unreliable-other: the program ended with status 3: "
                            + "sensor offline").endsWith("stopped\n");
        }
    }

    @Test
    void aChangedFileIsReloaded() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running serve = site.start("serve", file.toString(), "--duration", "40s", "--watch-config");
            assertThat(serve.waitFor("running:")).as(serve.out().toString()).isTrue();
            assertThat(serve.out().toString()).contains("reload: when the file changes\n");
            Files.writeString(file, Files.readString(file).replace("name: Ramp", "name: Ramp 2"));
            assertThat(serve.waitFor("reload: done: 1 objects removed or changed, 1 objects added or changed"))
                    .as(serve.out().toString()).isTrue();
            Files.writeString(file, Files.readString(file).replace("instance: 260001", "instance: 260009"));
            assertThat(serve.waitFor("reload: refused: device 260001 changed")).as(serve.out().toString()).isTrue();
            Files.writeString(file, "device: [\n");
            assertThat(serve.waitFor("reload: refused: " + file)).as(serve.out().toString()).isTrue();
            CliRun r = site.run("read", "260001", "ai:4", "object-name");
            assertThat(r.out()).contains("Ramp 2");
        }
    }

    @Test
    void aReloadThatFailsUnexpectedlyDoesNotEndTheLaterReloads() throws Exception {
        AtomicBoolean broken = new AtomicBoolean(true);
        StringWriter out = new StringWriter() {
            @Override
            public void write(String text, int from, int length) {
                if (text.startsWith("reload: refused") && broken.getAndSet(false)) {
                    throw new IllegalStateException("a defect");
                }
                super.write(text, from, length);
            }
        };
        String good = Files.readString(file);
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running serve = site.start(out, "serve", file.toString(), "--duration", "40s", "--watch-config");
            assertThat(serve.waitFor("running:")).as(out.toString()).isTrue();
            Files.writeString(file, "device: [\n");
            assertThat(serve.waitFor("reload: failed: IllegalStateException; restart serve")).as(out.toString())
                    .isTrue();
            Files.writeString(file, good.replace("name: Ramp", "name: Ramp 2"));
            assertThat(serve.waitFor("reload: done: 1 objects removed or changed")).as(out.toString()).isTrue();
        }
    }
}
