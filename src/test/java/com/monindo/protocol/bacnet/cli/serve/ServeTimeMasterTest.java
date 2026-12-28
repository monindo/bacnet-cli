package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.TimeSynchronization;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The {@code time-master} of {@code serve}: what another device receives, and what the file can say. */
class ServeTimeMasterTest {

    private static final String OBJECTS = "objects:\n  - {id: \"analog-input,1\", name: X}\n";

    @TempDir
    Path dir;
    private ServeSite site;

    @BeforeEach
    void site() throws Exception {
        site = new ServeSite(dir, Map.of("PATH", "/usr/bin:/bin"));
    }

    private static String file(String time) {
        return "device: {instance: 260601, name: Clock, time-master: {" + time + "}}\n"
                + "writes: {allow-from: [127.0.0.1]}\n" + OBJECTS;
    }

    private ServeConfig.TimeMasterSpec spec(String time) {
        return site.config(file(time)).devices().get(0).timeMaster().orElseThrow();
    }

    @Test
    void anotherDeviceGetsTheTimeAndNoClientChangesTheSettings() throws Exception {
        BlockingQueue<TimeSynchronization> received = new LinkedBlockingQueue<>();
        int port = TestPorts.udp();
        try (BACnetServer follower = BACnetServer.builder().device(260602, "Follower").vendor(999, "tests")
                .bindAddress(InetAddress.getLoopbackAddress()).port(port).broadcastAddress(
                        InetAddress.getLoopbackAddress()).announceOnStart(false).timeSyncListener(received::add).build()) {
            follower.start();
            String to = "[\"127.0.0.1:" + port + "\"]";
            try (Serve serve = site.start(file("every: 1h, recipients: " + to + ", utc-recipients: " + to))) {
                assertThat(site.lines).contains("the time to 2 recipients every 1h");
                TimeSynchronization local = received.poll(5, TimeUnit.SECONDS);
                TimeSynchronization utc = received.poll(5, TimeUnit.SECONDS);
                assertThat(local).isNotNull();
                assertThat(local.utc()).isFalse();
                assertThat(utc).isNotNull();
                assertThat(utc.utc()).isTrue();
                CliRun read = site.cli("read", site.at(), "device,260601", "time-synchronization-interval");
                assertThat(read.code()).as(read.err()).isZero();
                assertThat(read.out()).contains("60");
                CliRun shown = site.cli("--output", "table", "read", site.at(), "device,260601",
                        "time-synchronization-recipients", "utc-time-synchronization-recipients");
                assertThat(shown.code()).as(shown.err()).isZero();
                assertThat(shown.out()).contains(" 127.0.0.1:" + port).doesNotContain("constructed");
                CliRun denied = site.cli("write", site.at(), "device,260601", "1", "--property",
                        "time-synchronization-interval");
                assertThat(denied.code()).as(denied.err()).isEqualTo(4);
                assertThat(serve.metrics())
                        .contains("bacnet_server_time_synchronizations_sent_total{device=\"260601\"} 2");
                assertThat(serve.reload(site.config(file("every: 2h, recipients: " + to))))
                        .isEqualTo(Serve.Reload.RESTART_NEEDED);
            }
        }
    }

    @Test
    void theKeysGiveTheSettings() {
        ServeConfig.TimeMasterSpec t = spec("every: 1d, align: 190m, recipients: [broadcast, \"net:5:0a\"], "
                + "utc-recipients: [\"device:1001\", 192.0.2.10]");
        assertThat(t.every()).isEqualTo(Duration.ofDays(1));
        assertThat(t.align()).contains(Duration.ofMinutes(190));
        assertThat(t.settings().recipients()).hasSize(2);
        assertThat(t.settings().utcRecipients()).hasSize(2);
        assertThat(spec("every: 15m, align: 0m, recipients: [broadcast]").align()).contains(Duration.ZERO);
        assertThat(spec("every: 7m, recipients: [broadcast]").align()).isEmpty();
        assertThat(site.config("device: {instance: 1, name: X}\n" + OBJECTS).devices().get(0).timeMaster()).isEmpty();
    }

    @Test
    void behindAGatewayAnAddressIsOnTheNetworkOfTheGateway() throws Exception {
        String yaml = """
                gateway: {instance: 260610, name: Gateway, network: 12, virtual-network: 2612}
                devices:
                  - device: {instance: 260611, name: A, time-master: {every: 1h, recipients: [broadcast, 127.0.0.1]}}
                    objects:
                      - {id: "analog-input,1", name: X}
                """;
        assertThat(site.config(yaml).devices().get(0).timeMaster().orElseThrow().recipients())
                .allSatisfy(r -> assertThat(((com.monindo.protocol.bacnet.type.Recipient.OfAddress) r).value()
                        .networkNumber()).isEqualTo(12));
        try (Serve serve = site.start(yaml)) {
            String sent = "time_synchronizations_sent_total{device=\"260611\"} 2";
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!serve.metrics().contains(sent) && System.nanoTime() < end) {
                Thread.sleep(10); // the server sends on its own thread
            }
            assertThat(serve.metrics()).contains(sent);
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "recipients: [broadcast]                                      | the key 'every' is missing",
        "every: 30s, recipients: [broadcast]                          | expected a duration from 1m to 30d",
        "every: 90s, recipients: [broadcast]                          | give whole minutes",
        "every: 7m, align: 0m, recipients: [broadcast]                | an interval that divides a day",
        "every: 1h, align: 2d, recipients: [broadcast]                | align: expected a duration",
        "every: 1h                                                    | give 'recipients' or 'utc-recipients'",
        "every: 1h, recipients: [everybody]                           | give broadcast, device:INSTANCE",
        "every: 1h, recipients: [255.255.255.255]                     | give broadcast",
        "every: 1h, recipients: [224.0.0.1]                           | a multicast or broadcast address",
        "every: 1h, recipients: ['device:260601']                     | is the device itself",
        "every: 1h, recipients: [broadcast, broadcast]                | given twice",
        "every: 1h, recipients: [broadcast], writable: true           | writable"})
    void aWrongKeyIsRefused(String time, String message) {
        assertThatThrownBy(() -> spec(time)).isInstanceOf(CliException.class).hasMessageContaining(message.strip());
    }
}
