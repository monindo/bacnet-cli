package com.monindo.protocol.bacnet.cli.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A snapshot of a device with logs becomes a simulated device that fills them. */
class SnapshotLogsTest {

    private static final ObjectIdentifier LEVEL = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    @TempDir
    Path dir;

    private static DeviceObjectPropertyReference value(Optional<ObjectIdentifier> device) {
        return new DeviceObjectPropertyReference(LEVEL, PropertyIdentifier.PRESENT_VALUE, Optional.empty(), device);
    }

    @Test
    void theSimulationFillsTheLogsAndReadsNoOtherDevice() throws Exception {
        Path snapshot = dir.resolve("plant.json");
        Optional<ObjectIdentifier> elsewhere = Optional.of(ObjectIdentifier.of(ObjectType.DEVICE, 6301));
        try (TestSite plant = TestSite.empty(dir.resolve("plant"))) {
            plant.addDevice(6300, (byte) 6, "Plant", b -> b.allowRemoteLogMembers(true),
                    LocalObject.analogValue(1, "Level").commandable().relinquishDefault(new BACnetValue.Real(4f)).build(),
                    LocalObject.trendLog(1, "Changes").logDeviceObjectProperty(LEVEL,
                            PropertyIdentifier.PRESENT_VALUE).logChanges(1f).bufferSize(20).build(),
                    LocalObject.trendLogMultiple(1, "Levels").logMembers(List.of(value(Optional.empty()),
                            value(elsewhere))).logInterval(Duration.ofSeconds(1)).bufferSize(20).build());
            CliRun r = plant.run("snapshot", "6300", "--file", snapshot.toString());
            assertThat(r.code()).as(r.err()).isZero();
        }
        int port = TestPorts.udp();
        try (TestSite site = TestSite.empty(dir.resolve("site")).realNetwork()) {
            TestSite.Running sim = site.start("--bind", "127.0.0.1", "--port", String.valueOf(port), "--broadcast",
                    "127.0.0.1", "--yes", "sim", "--from", snapshot.toString(), "--device", "6300", "--allow-write",
                    "127.0.0.1", "--duration", "60s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            assertThat(sim.out().toString()).contains("trend-log-multiple,1: 1 logged property left out")
                    .doesNotContain("not simulated");
            cli(site, port, "write", "analog-value,1", "9", "--priority", "8");
            boolean filled = false;
            for (int i = 0; i < 100 && !filled; i++) {
                Thread.sleep(100);
                filled = cli(site, port, "trend", "trend-log-multiple,1").contains("\"value\":9.0")
                        && cli(site, port, "trend", "trend-log,1").contains("\"value\":9.0");
            }
            assertThat(filled).as(cli(site, port, "trend", "trend-log-multiple,1")).isTrue();
        }
    }

    private static String cli(TestSite site, int port, String command, String... args) throws Exception {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port", String.valueOf(TestPorts.udp()),
                "--broadcast", "127.0.0.1", "--yes", command, "127.0.0.1:" + port));
        all.addAll(List.of(args));
        CliRun r = site.run(all.toArray(String[]::new));
        assertThat(r.code()).as(r.err()).isZero();
        return r.out();
    }
}
