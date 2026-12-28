package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.safety.AuditTrail;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.ListElementPolicy;
import com.monindo.protocol.bacnet.server.ServerLimits;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

    private BACnetServer forwarding(boolean open) throws Exception {
        return site.addDevice(6004, (byte) 4, "Alarm server", b -> (open
                        ? b.listElementPolicy(ListElementPolicy.allowAll()) : b)
                        .limits(ServerLimits.builder().maxIAmPerSecond(100).build()), // each run asks Who-Is
                LocalObject.notificationClass(1, "Class").recipients(List.of(new Destination(
                        new DaysOfWeek(true, true, true, true, true, true, true), new BACnetValue.Time(0, 0, 0, 0),
                        new BACnetValue.Time(23, 59, 59, 99), new Recipient.OfDevice(new ObjectIdentifier(
                                ObjectType.DEVICE, 6004)), 1, false, EventTransitions.ALL))).build(),
                LocalObject.notificationForwarder(1, "Forwarder").build(),
                LocalObject.eventLog(1, "Site events").build(),
                LocalObject.analogValue(2, "Level").presentValue(5f).writable()
                        .eventReporting(LocalObject.EventReporting.alarm(1, EventType.OUT_OF_RANGE, 100))
                        .outOfRange(new LocalObject.OutOfRange(80, 0, 1, true, true, 0)).build());
    }

    private List<Map<String, Object>> subscriptions() throws Exception {
        CliRun r = site.run("recipients", "show", "6004", "nf:1");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("object", "notification-forwarder,1").containsEntry("notificationClass", null);
        return ((List<?>) doc.get("subscriptions")).stream().map(EventCommandsTest::map).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @Test
    void aSubscriptionToAForwarderIsAddedRenewedShownAndRemoved() throws Exception {
        forwarding(true);
        assertThat(subscriptions()).isEmpty();
        CliRun dry = site.run("--dry-run", "recipients", "subscribe", "6004", "nf:1", "192.0.2.10");
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("add-list-element", "\"dryRun\": true");
        assertThat(subscriptions()).isEmpty();
        CliRun add = site.run("--yes", "recipients", "subscribe", "6004", "nf:1", "192.0.2.10", "--for", "30m",
                "--process-id", "7", "--confirmed");
        assertThat(add.code()).as(add.err()).isZero();
        assertThat(subscriptions()).singleElement().satisfies(s -> assertThat(s).containsEntry("recipient",
                "192.0.2.10:47808").containsEntry("processId", 7L).containsEntry("confirmed", true)
                .containsEntry("minutesRemaining", 30L));
        assertThat(site.run("--yes", "recipients", "subscribe", "6004", "nf:1", "192.0.2.10", "--for", "2h",
                "--process-id", "7").code()).isZero();
        assertThat(subscriptions()).singleElement().satisfies(s -> assertThat(s).containsEntry("minutesRemaining",
                120L));
        assertThat(site.run("--yes", "recipients", "subscribe", "6004", "nf:1", "net:5:0a").code()).isZero();
        CliRun table = site.onTerminal("recipients", "show", "6004", "nf:1");
        assertThat(table.out()).contains("SUBSCRIBED RECIPIENT", "192.0.2.10:47808", "net 5 mac 0a");
        assertThat(site.run("--yes", "recipients", "unsubscribe", "6004", "nf:1", "192.0.2.10", "--process-id", "8")
                .err()).contains("no such subscription");
        CliRun gone = site.run("--yes", "recipients", "unsubscribe", "6004", "nf:1", "192.0.2.10");
        assertThat(gone.code()).as(gone.err()).isZero();
        assertThat(subscriptions()).hasSize(1);
        assertThat(Files.readString(site.state().resolve(AuditTrail.FILE))).contains("add-list-element",
                "remove-list-element", "192.0.2.10:47808");
    }

    @Test
    void aSubscriptionThatMustNotBeSentIsRefused() throws Exception {
        forwarding(false);
        List<String> base = List.of("--yes", "recipients", "subscribe", "6004");
        for (List<String> wrong : List.of(List.of("nf:1", "255.255.255.255"), List.of("nc:1", "192.0.2.10"),
                List.of("1", "192.0.2.10"), List.of("ai:1", "192.0.2.10"), List.of("nf:1", "192.0.2.10", "--for", "8d"),
                List.of("nf:1", "192.0.2.10", "--for", "30s"), List.of("nf:1", "net:0:0a"),
                List.of("nf:1", "192.0.2.10", "--process-id", "4294967296"))) {
            List<String> all = new ArrayList<>(base);
            all.addAll(wrong);
            assertThat(site.run(all.toArray(String[]::new)).code()).as(wrong.toString()).isEqualTo(2);
        }
        assertThat(site.run("--read-only", "--yes", "recipients", "subscribe", "6004", "nf:1", "192.0.2.10").code())
                .isEqualTo(5);
        CliRun denied = site.run("--yes", "recipients", "subscribe", "6004", "nf:1", "192.0.2.10");
        assertThat(denied.code()).isEqualTo(4);
        assertThat(subscriptions()).isEmpty();
    }

    @Test
    void aPermanentDestinationOfAForwarderTakesDaysAndAWindow() throws Exception {
        forwarding(true);
        CliRun add = site.run("--yes", "recipients", "add", "6004", "nf:1", "device:1001", "--days", "mon,fri",
                "--from", "08:00", "--to", "17:30");
        assertThat(add.code()).as(add.err()).isZero();
        CliRun show = site.run("recipients", "show", "6004", "nf:1");
        Map<String, Object> entry = map(((List<?>) JsonReader.readObject(show.out()).get("recipients")).get(0));
        assertThat(entry).containsEntry("days", List.of("mon", "fri"));
        assertThat((String) entry.get("from")).startsWith("08:00");
        assertThat((String) entry.get("to")).startsWith("17:30");
        for (String[] wrong : new String[][] {{"--days", "monday"}, {"--from", "8"}, {"--from", "18:00", "--to",
                "06:00"}}) {
            List<String> all = new ArrayList<>(List.of("--yes", "recipients", "add", "6004", "nf:1", "device:1002"));
            all.addAll(List.of(wrong));
            assertThat(site.run(all.toArray(String[]::new)).code()).isEqualTo(2);
        }
        assertThat(site.run("--yes", "recipients", "remove", "6004", "nf:1", "device:1001").code()).isZero();
        assertThat(site.onTerminal("recipients", "show", "6004", "nf:1").err()).contains("sends no notification");
    }

    @Test
    void eventLogReadsTheNotificationsInEachFormat() throws Exception {
        BACnetServer server = forwarding(true);
        ObjectIdentifier level = new ObjectIdentifier(ObjectType.ANALOG_VALUE, 2);
        server.updatePresentValue(level, new BACnetValue.Real(90));
        server.updatePresentValue(level, new BACnetValue.Real(20));
        CliRun r = site.run("event-log", "6004", "el:1");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        List<Map<String, Object>> records = ((List<?>) doc.get("records")).stream().map(EventCommandsTest::map)
                .filter(m -> "notification".equals(m.get("kind"))).toList();
        assertThat(doc).containsEntry("schema", "bacnet-cli/event-log/1").containsEntry("undecoded", 0L);
        assertThat(records).extracting(m -> m.get("toState")).containsExactly("high-limit", "normal");
        assertThat(records.get(0)).containsEntry("device", 6004L).containsEntry("object", "analog-value,2")
                .containsEntry("eventType", "out-of-range").containsEntry("fromState", "normal");
        assertThat((List<?>) records.get(0).get("eventValues")).isNotEmpty();
        CliRun last = site.run("--output", "csv", "event-log", "6004", "Site events", "--last", "1");
        assertThat(last.out().lines().toList()).hasSize(2).last().asString().contains("high-limit,normal");
        assertThat(site.onTerminal("event-log", "6004", "el:1").out()).contains("normal -> high-limit");
        assertThat(site.run("event-log", "6004", "el:1", "--limit", "1").code()).isEqualTo(6);
        assertThat(site.run("event-log", "6004", "el:1", "--from", "2030-01-01").out()).contains("\"count\": 0");
        assertThat(site.run("event-log", "6004", "ai:1").code()).isEqualTo(2);
        assertThat(site.run("event-log", "6004", "el:1", "--to", "2026-12-21").code()).isEqualTo(2);
        assertThat(site.run("trend", "6004", "el:1").err()).contains("bacnet event-log");
    }
}
