package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code listen}, {@code recipients} and {@code enrollments}. */
class EventCommandsTest {

    private static final String DEVICE = "6003";
    private static final ObjectIdentifier NC = new ObjectIdentifier(ObjectType.NOTIFICATION_CLASS, 10);

    @TempDir
    Path dir;

    private TestSite site;
    private ScriptedDevice device;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir);
        device = site.addScripted(6003, (byte) 3);
        device.put(NC, PropertyIdentifier.RECIPIENT_LIST, new BACnetValue.ValueList(List.of()));
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private List<?> recipients() throws Exception {
        CliRun r = site.run("recipients", "show", DEVICE, "10");
        assertThat(r.code()).as(r.err()).isZero();
        return (List<?>) JsonReader.readObject(r.out()).get("recipients");
    }

    @Test
    void addAndRemoveWriteTheWholeList() throws Exception {
        assertThat(recipients()).isEmpty();
        CliRun dry = site.run("--dry-run", "recipients", "add", DEVICE, "10", "192.0.2.10");
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(recipients()).isEmpty();
        CliRun add = site.run("--yes", "recipients", "add", DEVICE, "10", "192.0.2.10", "--process-id", "7",
                "--confirmed", "--transitions", "to-offnormal,to-normal");
        assertThat(add.code()).as(add.err()).isZero();
        assertThat(site.run("--yes", "recipients", "add", DEVICE, "10", "device:1001").code()).isZero();
        assertThat(recipients()).hasSize(2);
        CliRun table = site.onTerminal("recipients", "show", DEVICE, "10");
        assertThat(table.out()).contains("192.0.2.10:47808", "device:1001", "to-offnormal to-normal");
        CliRun same = site.run("--yes", "recipients", "add", DEVICE, "10", "device:1001");
        assertThat(same.err()).contains("already");
        CliRun gone = site.run("--yes", "recipients", "remove", DEVICE, "10", "192.0.2.10:47808");
        assertThat(gone.code()).as(gone.err()).isZero();
        assertThat(recipients()).hasSize(1);
        CliRun none = site.run("--yes", "recipients", "remove", DEVICE, "10", "device:5");
        assertThat(none.err()).contains("no such destination");
    }

    @Test
    void addRefusesWhatItMustNotSend() throws Exception {
        assertThat(site.run("--yes", "recipients", "add", DEVICE, "10", "255.255.255.255").code()).isEqualTo(2);
        assertThat(site.run("--yes", "recipients", "add", DEVICE, "10", "224.0.0.1").code()).isEqualTo(2);
        assertThat(site.run("--yes", "recipients", "add", DEVICE, "10", "somewhere").code()).isEqualTo(2);
        assertThat(site.run("--read-only", "--yes", "recipients", "add", DEVICE, "10", "192.0.2.10").code())
                .isNotZero();
        assertThat(recipients()).isEmpty();
    }

    @Test
    void listenPrintsTheNotificationsThatArrive() throws Exception {
        TestSite.Running run = site.start("--output", "jsonl", "listen", "--count", "1", "--duration", "30s");
        for (int i = 0; i < 200 && !run.result().isDone(); i++) {
            device.announceAlarm(1, "too hot");
            Thread.sleep(50);
        }
        CliRun r = run.result().get(30, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out().lines().toList()).singleElement().asString()
                .contains("\"toState\":\"high-limit\"", "too hot", "\"processId\":7");
    }

    @Test
    void listenEndsAfterItsDurationWithoutNotification() {
        CliRun r = site.run("listen", "--duration", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.err()).contains("no notification arrived");
        assertThat(site.run("listen", "--duration", "2d").code()).isEqualTo(2);
    }

    @Test
    void enrollmentsListsTheEventSources() throws Exception {
        site.addDevice(6002, (byte) 2, "Air handler", b -> b,
                LocalObject.analogValue(1, "Alarm point").eventReporting(LocalObject.EventReporting.alarm(1,
                        EventType.OUT_OF_RANGE, 100)).build());
        CliRun r = site.run("enrollments", "6002");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("out-of-range");
    }
}
