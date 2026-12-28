package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliRun;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The logs of {@code serve}: several objects at an interval, and one object at each change. */
class ServeTrendLogsTest {

    private static final int DEVICE = 260501;
    private static final String SITE = """
            device: {instance: 260501, name: Rooms}
            writes: {allow-from: [127.0.0.1]}
            objects:
              - {id: "analog-value,1", name: Room, value: 20, writable: true}
              - {id: "binary-value,1", name: Fan, value: active}
              - {id: "trend-log-multiple,1", name: Room log, log: {objects: ["analog-value,1", "binary-value,1"],
                  every: 1s, buffer: 100}}
              - {id: "trend-log,1", name: Changes, log: {object: "analog-value,1", on-change: 2}}
              - {id: "trend-log,2", name: Fan changes, log: {object: "binary-value,1", on-change: true}}
            """;

    @TempDir
    Path dir;
    private ServeSite site;

    @BeforeEach
    void site() throws Exception {
        site = new ServeSite(dir, Map.of("PATH", "/usr/bin:/bin"));
    }

    private String trend(String object) {
        CliRun r = site.cli("--output", "csv", "trend", site.at(), object);
        assertThat(r.code()).as(r.err()).isZero();
        return r.out();
    }

    @Test
    void theLogsFillByThemselves() throws Exception {
        try (Serve serve = site.start(SITE)) {
            assertThat(site.lines).contains("3 trend logs");
            assertThat(ServeSite.eventually(() -> trend("trend-log-multiple,1").contains(",values,20,1")))
                    .as(trend("trend-log-multiple,1")).isTrue();
            assertThat(site.cli("write", site.at(), "analog-value,1", "21", "--priority", "8").code()).isZero();
            assertThat(site.cli("write", site.at(), "analog-value,1", "25", "--priority", "8").code()).isZero();
            assertThat(ServeSite.eventually(() -> trend("trend-log,1").contains(",value,25"))).isTrue();
            assertThat(trend("trend-log,1")).as("a change below the increment").doesNotContain(",value,21");
            assertThat(trend("trend-log,2")).contains(",value,1");
            CliRun denied = site.cli("write", site.at(), "trend-log-multiple,1", "100", "--property", "log-interval");
            assertThat(denied.code()).as(denied.err()).isEqualTo(4);
            assertThat(serve.serverOf(DEVICE).orElseThrow().presentValue(ObjectIdentifier.of(ObjectType.ANALOG_VALUE,
                    1))).isEqualTo(new BACnetValue.Real(25));
        }
    }

    @Test
    void theRecordsStayAfterAStop() throws Exception {
        Files.createDirectories(dir.resolve("state"));
        String config = SITE + "state-dir: state\n";
        String before;
        try (Serve serve = site.start(config)) {
            assertThat(ServeSite.eventually(() -> trend("trend-log-multiple,1").contains(",values,"))).isTrue();
            before = trend("trend-log-multiple,1").lines().filter(l -> l.contains(",values,")).findFirst()
                    .orElseThrow();
        }
        try (Serve serve = site.start(config)) {
            assertThat(trend("trend-log-multiple,1")).contains(before);
        }
    }
}
