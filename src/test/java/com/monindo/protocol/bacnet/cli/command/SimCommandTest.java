package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SimCommandTest {

    @TempDir
    Path dir;

    private Path ede;

    @BeforeEach
    void exportASet() throws Exception {
        ede = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("source"))) {
            site.addDevice(6002, (byte) 2, "Annex");
            CliRun r = site.run("ede", "export", "6001", "6002", "--dir", ede.toString(), "--prefix", "Plant");
            assertThat(r.code()).as(r.err()).isZero();
        }
    }

    @Test
    void oneDeviceAnswersReadsAndRefusesWrites() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running sim = site.start("sim", "--ede", ede.toString(), "--prefix", "Plant", "--device", "6001",
                    "--generator", "square", "--period", "1s", "--duration", "4s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun r = site.run("read", "6001", "ai:1", "pv");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.out()).contains("present-value");
            r = site.run("write", "6001", "ao:1", "5", "--priority", "8", "--yes");
            assertThat(r.code()).isEqualTo(4);
            assertThat(r.err()).contains("write-access-denied");
            r = site.run("read", "6001", "device,6001", "vendor-name", "model-name");
            assertThat(r.out()).contains("Simulator", "EDE simulator");
            CliRun end = sim.end();
            assertThat(end.code()).as(end.err()).isZero();
            assertThat(end.out()).contains("start: a link in memory", "mode: device 6001",
                    "device 6001: 4 objects, ", "writes: refused", "generator: square on 1 analog inputs, every 1s",
                    "running: stop with Ctrl+C").endsWith("stopped\n");
        }
    }

    @Test
    void aGatewayRoutesToEveryDeviceOfTheSet() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running sim = site.start("sim", "--ede", ede.toString(), "--prefix", "Plant", "--gateway", "7000",
                    "--network", "5", "--virtual-network", "6", "--duration", "6s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun r = site.run("discover", "--wait", "1s");
            assertThat(r.code()).as(r.err()).isZero();
            List<?> devices = (List<?>) JsonReader.readObject(r.out()).get("devices");
            List<Object> instances = devices.stream().map(d -> (Object) ((Map<?, ?>) d).get("instance")).toList();
            assertThat(instances).contains(6001L, 6002L, 7000L);
            r = site.run("read", "6002", "ai:1", "pv");
            assertThat(r.code()).as(r.err()).isZero();
            CliRun end = sim.end();
            assertThat(end.out()).contains("mode: gateway 7000 on network 5, devices on virtual network 6",
                    "device 6001: 4 objects", "device 6002: 4 objects");
        }
    }

    @Test
    void wrongOptionsAreUsageErrors() throws Exception {
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            String d = ede.toString();
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "9").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--period", "2s").code())
                    .isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--generator", "walk",
                    "--period", "0s").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--duration", "0s")
                    .code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--state-dir",
                    dir.resolve("none").toString()).code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--allow-write",
                    "not-an-address").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--vendor-id", "70000")
                    .code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--max-objects", "0")
                    .code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--gateway", "6001", "--network", "5",
                    "--virtual-network", "6").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--gateway", "7000", "--network", "5",
                    "--virtual-network", "5").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--gateway", "7000", "--network", "0",
                    "--virtual-network", "5").code()).isEqualTo(2);
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--gateway", "7000", "--network", "5",
                    "--virtual-network", "6", "--name", "x").code()).isEqualTo(2);
            assertThat(site.run("--output", "json", "sim", "--ede", d, "--prefix", "Plant", "--device", "6001")
                    .code()).isEqualTo(2);
            Files.writeString(dir.resolve("state"), "x");
            assertThat(site.run("sim", "--ede", d, "--prefix", "Plant", "--device", "6001", "--allow-write",
                    "192.0.2.1", "--state-dir", dir.resolve("state").toString()).code()).isEqualTo(2);
        }
    }

    @Test
    void writesPermittedAndStateKeptAreReported() throws Exception {
        Path state = Files.createDirectories(dir.resolve("states"));
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running sim = site.start("sim", "--ede", ede.toString(), "--prefix", "Plant", "--device", "6002",
                    "--allow-write", "192.0.2.1", "--allow-write", "192.0.2.1", "--state-dir", state.toString(),
                    "--duration", "1s", "--name", "Renamed", "--vendor-id", "998", "--generator", "walk",
                    "--period", "1s", "--seed", "7");
            CliRun end = sim.end();
            assertThat(end.code()).as(end.err()).isZero();
            assertThat(end.out()).contains("writes: permitted from 192.0.2.1\n", "state: " + state.toAbsolutePath(),
                    "generator: walk");
        }
    }
}
