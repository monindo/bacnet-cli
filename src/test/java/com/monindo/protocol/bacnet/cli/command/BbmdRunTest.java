package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet bbmd run}: a BBMD on loopback that a node of the CLI registers with. */
class BbmdRunTest {

    @TempDir
    Path dir;

    private TestSite site;

    @BeforeEach
    void start() throws Exception {
        site = TestSite.empty(dir.resolve("site")).realNetwork();
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private static int freePort() throws Exception {
        try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            return s.getLocalPort();
        }
    }

    private static String loopback(int port) {
        return "127.0.0.1:" + port;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object o) {
        return (List<Map<String, Object>>) o;
    }

    @Test
    void aForeignDeviceRegistersAndTheTablesAreRead() throws Exception {
        int bbmd = freePort();
        int client = freePort();
        int sink = freePort();
        TestSite.Running run = site.start("--output", "jsonl", "--bind", "127.0.0.1", "--port",
                String.valueOf(bbmd), "--broadcast", loopback(sink), "bbmd", "run", "--peer", "192.0.2.1",
                "--foreign-devices", "4", "--duration", "60s");
        assertThat(run.waitFor("\"event\":\"started\"")).as(run.out().toString()).isTrue();

        CliRun show = site.runWithoutTimeouts("--output", "json", "--bind", "127.0.0.1", "--port",
                String.valueOf(client), "--broadcast", loopback(sink), "--bbmd", loopback(bbmd), "bbmd", "show",
                loopback(bbmd));
        assertThat(show.code()).as(show.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(show.out());
        assertThat(list(doc.get("bdt"))).extracting(e -> e.get("address"))
                .containsExactly(loopback(bbmd), "192.0.2.1:47808");
        assertThat(list(doc.get("bdt"))).extracting(e -> e.get("mask"))
                .containsOnly("255.255.255.255");
        assertThat(list(doc.get("fdt"))).extracting(e -> e.get("address")).containsExactly(loopback(client));
        assertThat(run.waitFor("\"event\":\"registered\",\"address\":\"" + loopback(client) + "\""))
                .as(run.out().toString()).isTrue();

        run.interrupt();
        assertThat(run.out().toString()).as("the stop hook returns after the last event, as the process ends then")
                .contains("stopped");
        CliRun end = run.end();
        assertThat(end.code()).as(end.err()).isZero();
        assertThat(end.err()).contains("bbmd: running on " + loopback(bbmd), "foreign devices: up to 4 from any "
                + "sender", "For a test network only");
        assertThat(end.out()).contains("\"schema\":\"bacnet-cli/bbmd-run/1\"", "\"event\":\"stopped\"");
    }

    @Test
    void theFilterRefusesOtherSenders() throws Exception {
        int bbmd = freePort();
        int sink = freePort();
        TestSite.Running run = site.start("--bind", "127.0.0.1", "--port", String.valueOf(bbmd), "--broadcast",
                loopback(sink), "bbmd", "run", "--allow-foreign", "192.0.2.0/24", "--duration", "60s");
        assertThat(run.waitFor("started")).as(run.out().toString()).isTrue();
        site.runWithoutTimeouts("--timeout", "500ms", "--retries", "0", "--bind", "127.0.0.1", "--port",
                String.valueOf(freePort()), "--broadcast", loopback(sink), "--bbmd", loopback(bbmd), "ping", "1",
                "--count", "1");
        CliRun show = site.runWithoutTimeouts("--output", "json", "--bind", "127.0.0.1", "--port",
                String.valueOf(freePort()), "--broadcast", loopback(sink), "bbmd", "show", loopback(bbmd));
        assertThat(show.code()).as(show.err()).isZero();
        assertThat(list(JsonReader.readObject(show.out()).get("fdt"))).isEmpty();
        assertThat(list(JsonReader.readObject(show.out()).get("bdt"))).isEmpty();
        run.interrupt();
        assertThat(run.end().out()).doesNotContain("registered");
    }

    @Test
    void wrongSettingsAreUsageErrors() throws Exception {
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--foreign-devices", "129").err())
                .contains("--foreign-devices: must be 0 to 128");
        assertThat(site.run("--bind", "0.0.0.0", "bbmd", "run", "--peer", "192.0.2.1").err())
                .contains("not 0.0.0.0");
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--foreign-devices", "0", "--allow-foreign",
                "192.0.2.0/24").err()).contains("--allow-foreign goes with --foreign-devices 1 or more");
        assertThat(site.run("--bind", "127.0.0.1", "--bbmd", "192.0.2.1", "bbmd", "run").err())
                .contains("does not register with another BBMD");
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--allow-foreign", "192.0.2.0/33").err())
                .contains("the prefix length is 0 to 32");
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--peer", "192.0.2.1/x").code())
                .isEqualTo(2);
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--max-broadcasts", "0").err())
                .contains("--max-broadcasts: must be 1 to 10000");
        assertThat(site.run("--bind", "127.0.0.1", "bbmd", "run", "--duration", "0s").err())
                .contains("--duration: must be 1s to 30d");
    }
}
