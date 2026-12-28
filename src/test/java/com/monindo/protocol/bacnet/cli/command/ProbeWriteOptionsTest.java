package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.DeviceControlPolicy;
import com.monindo.protocol.bacnet.server.FileWritePolicy;
import com.monindo.protocol.bacnet.server.ListElementPolicy;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.server.ObjectManagementPolicy;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.Recipient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The options of {@code bacnet probe-write} that permit more checks: what each one does, and what it takes back. */
class ProbeWriteOptionsTest {

    private static final int OPEN = 6010;
    private static final int SCRIPTED = 6011;
    private static final String SECRET = "s3cret-pass";
    private static final ObjectIdentifier DEVICE = ObjectIdentifier.of(ObjectType.DEVICE, SCRIPTED);
    private static final ObjectIdentifier SCHEDULE = ObjectIdentifier.of(ObjectType.SCHEDULE, 1);
    private static final ObjectIdentifier NC = ObjectIdentifier.of(ObjectType.NOTIFICATION_CLASS, 1);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final byte[] CONFIG = "line one\nline two\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dir;
    private TestSite site;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir.resolve("site")).directory(dir);
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private static Map<?, ?> check(Map<String, Object> report, String name) {
        return ((List<?>) report.get("checks")).stream().map(c -> (Map<?, ?>) c)
                .filter(c -> c.get("check").equals(name)).findFirst().orElseThrow();
    }

    private static List<String> outcomes(Map<String, Object> report) {
        return ((List<?>) report.get("checks")).stream().map(c -> (Map<?, ?>) c)
                .map(c -> c.get("check") + " " + c.get("outcome")).toList();
    }

    private BACnetServer open() throws Exception {
        Destination present = new Destination(new DaysOfWeek(true, true, true, true, true, true, true),
                new BACnetValue.Time(0, 0, 0, 0), new BACnetValue.Time(23, 59, 59, 99), new Recipient.OfDevice(
                        ObjectIdentifier.of(ObjectType.DEVICE, OPEN)), 1, false, EventTransitions.ALL);
        return site.addDevice(OPEN, (byte) 10, "Bench", b -> b.objectManagementPolicy(ObjectManagementPolicy.allowAll())
                .listElementPolicy(ListElementPolicy.allowAll()).fileWritePolicy(FileWritePolicy.allowAll())
                .deviceControlPolicy(DeviceControlPolicy.allowAll()).deviceControlPassword(SECRET.toCharArray())
                .reinitializeHandler(x -> { }).alarmAcknowledgementPolicy(AlarmAcknowledgementPolicy.allowAll()),
                LocalObject.notificationClass(1, "Class").ackRequired(EventTransitions.ALL).recipients(List.of(present)).build(),
                LocalObject.schedule(1, "Hours").scheduleDefault(new BACnetValue.Real(1)).build(),
                LocalObject.file(1, "Config").content(CONFIG).maxFileSize(4096).build(),
                LocalObject.analogValue(1, "Alarm point").eventReporting(LocalObject.EventReporting.alarm(1,
                        EventType.OUT_OF_RANGE, 100)).build());
    }

    /** A scripted device that announces some services, by their bits. */
    private ScriptedDevice scripted(int... bits) throws Exception {
        ScriptedDevice d = site.addScripted(SCRIPTED, (byte) 11);
        boolean[] services = new boolean[41];
        for (int b : bits) {
            services[b] = true;
        }
        d.put(DEVICE, PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED, new BACnetValue.BitString(services));
        d.put(DEVICE, PropertyIdentifier.OBJECT_LIST, new BACnetValue.ValueList(List.of(
                new BACnetValue.ObjectId(DEVICE), new BACnetValue.ObjectId(AV1))));
        return d;
    }

    private String audit() throws Exception {
        try (Stream<Path> s = Files.walk(site.state())) {
            return Files.readString(s.filter(x -> x.getFileName().toString().equals("audit.jsonl")).findFirst()
                    .orElseThrow());
        }
    }

    @Test
    void createdObjectsTheDestinationAndTheWeekLeaveNoTrace() throws Exception {
        open();
        String before = site.run("read", "6010", "device,6010", "object-list").out()
                + site.run("recipients", "list", "6010", "1").out() + site.run("schedule", "show", "6010", "schedule,1").out();
        CliRun r = site.run("--yes", "probe-write", "6010", "--allow-objects", "--object", "nc:1", "--object",
                "schedule:1");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(outcomes(report)).as(r.out()).containsExactly("create-by-type pass", "create-by-identifier pass",
                "create-with-values pass", "delete-object pass", "add-list-element pass", "remove-list-element pass",
                "schedule-week pass", "schedule-day pass");
        assertThat(report).containsEntry("notRestored", List.of());
        assertThat(report.get("settings").toString()).contains("allowObjects=true", "restart=false");
        assertThat(site.run("read", "6010", "device,6010", "object-list").out()
                + site.run("recipients", "list", "6010", "1").out()
                + site.run("schedule", "show", "6010", "schedule,1").out()).isEqualTo(before);
        assertThat(audit()).contains("create-object", "delete-object", "add-list-element", "remove-list-element");
    }

    @Test
    void theFileTheAlarmAndTheCommunicationAreChecked() throws Exception {
        BACnetServer server = open();
        server.setEventState(AV1, EventState.HIGH_LIMIT, Instant.parse("2026-12-21T09:00:00Z"));
        site.env("BACNET_DEVICE_PASSWORD", SECRET);
        CliRun r = site.run("--yes", "probe-write", "6010", "--allow-file", "--object", "file:1", "--acknowledge",
                "av:1", "--communication-control");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(outcomes(report)).as(r.out()).containsExactly("acknowledge-alarm pass", "write-file pass",
                "communication-control pass");
        assertThat(r.err()).contains("the run acknowledges to-offnormal. Nothing can take this back.",
                "writes the same 18 octets back", "for a moment");
        assertThat(r.out() + r.err() + audit()).doesNotContain(SECRET);
        assertThat(audit()).contains("\"state\":\"enable\"", "acknowledge-alarm");
        CliRun again = site.run("--yes", "probe-write", "6010", "--acknowledge", "av:1");
        assertThat(again.code()).isEqualTo(5);
        assertThat(again.err()).contains("no");
    }

    @Test
    void aWrongPasswordIsNotAFault() throws Exception {
        open();
        CliRun r = site.run("--yes", "probe-write", "6010", "--communication-control", "--restart");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("communication-control not-applicable",
                "restart not-applicable");
        assertThat(r.out()).contains("BACNET_DEVICE_PASSWORD");
    }

    @Test
    void theClockFollowsOrTheCheckSaysThatItDoesNot() throws Exception {
        ScriptedDevice d = scripted(12, 14, 15, 32, 36).clockOffset(Duration.ofMinutes(5));
        CliRun r = site.run("--yes", "probe-write", "6011", "--time-sync");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(d.received).contains("time-synchronization", "utc-time-synchronization");
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(outcomes(report)).containsExactly("time-sync-utc fail", "time-sync-local fail");
        d.clockOffset(Duration.ZERO);
        assertThat(outcomes(JsonReader.readObject(site.run("--yes", "probe-write", "6011", "--time-sync").out())))
                .containsExactly("time-sync-utc pass", "time-sync-local pass");
        d.withoutClock();
        assertThat(outcomes(JsonReader.readObject(site.run("--yes", "probe-write", "6011", "--time-sync").out())))
                .containsExactly("time-sync-utc not-applicable", "time-sync-local not-applicable");
    }

    @Test
    void aBackupIsRestoredAndTheDeviceRestarts() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).password(SECRET).file(1, CONFIG).file(2, new byte[] {0, 1});
        site.env("BACNET_DEVICE_PASSWORD", SECRET);
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(outcomes(JsonReader.readObject(r.out()))).as(r.out()).containsExactly("backup pass", "restore pass");
        assertThat(d.received).containsSubsequence("reinit 2 with password", "reinit 3 with password",
                "reinit 4 with password", "reinit 5 with password").doesNotContain("reinit 6 with password");
        assertThat(d.content(1)).isEqualTo(CONFIG);
        assertThat(r.err()).contains("THE RUN RESTORES THE CONFIGURATION", "the backup is in");
        try (Stream<Path> s = Files.list(dir)) {
            Path set = s.filter(x -> x.getFileName().toString().startsWith("probe-write-backup-6011-")).findFirst()
                    .orElseThrow();
            assertThat(site.run("--dry-run", "restore", "6011", "--dir", set.toString()).code()).isZero();
        }
        d.put(DEVICE, PropertyIdentifier.TIME_OF_DEVICE_RESTART, new BACnetValue.Unsigned(1));
        d.answer(20, x -> {
            d.put(DEVICE, PropertyIdentifier.TIME_OF_DEVICE_RESTART, new BACnetValue.Unsigned(2));
            return null;
        });
        CliRun restart = site.run("--yes", "probe-write", "6011", "--restart");
        assertThat(outcomes(JsonReader.readObject(restart.out()))).as(restart.out()).containsExactly("restart pass");
        assertThat(restart.err()).contains("THE DEVICE RESTARTS");
        d.answer(20, x -> {
            d.put(DEVICE, PropertyIdentifier.TIME_OF_DEVICE_RESTART, new BACnetValue.Unsigned(3));
            throw new IllegalStateException("no answer"); // it restarts at once
        });
        assertThat(outcomes(JsonReader.readObject(site.run("--yes", "probe-write", "6011", "--restart").out())))
                .containsExactly("restart variant");
        assertThat(r.out() + r.err() + restart.out() + restart.err() + audit()).doesNotContain(SECRET);
    }

    @Test
    void ctrlCEndsTheBackupOnTheDevice() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG).slowBackup();
        TestSite.Running run = site.start("--yes", "probe-write", "6011", "--backup");
        long end = System.nanoTime() + 20_000_000_000L;
        while (d.backupState() == 0 && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        Thread.sleep(300); // the command waits for the backup state
        run.interrupt();
        CliRun r = run.end();
        assertThat(d.backupState()).as(r.err()).isZero();
        assertThat(d.received.stream().filter("reinit 3"::equals)).hasSize(1);
        assertThat(r.err()).contains("ending the procedure on the device", "report written");
        assertThat(JsonReader.readObject(r.out()).get("settings").toString()).contains("stopped=true");
    }

    @Test
    void ctrlCInARestoreAbortsItAndNamesTheBackup() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, new byte[20_000]);
        d.answer(7, x -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new byte[] {0x09, 0};
        });
        TestSite.Running run = site.start("--yes", "probe-write", "6011", "--backup", "--restore");
        long end = System.nanoTime() + 20_000_000_000L;
        while (!d.received.contains("7") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        run.interrupt();
        CliRun r = run.end();
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(d.received).contains("reinit 6").doesNotContain("reinit 5");
        assertThat(r.err()).contains("NOT RESTORED: device,6011 the configuration", "Use bacnet restore");
        assertThat(JsonReader.readObject(r.out()).get("notRestored").toString()).contains("what=the configuration");
    }

    @Test
    void aCreationWithoutAnAnswerIsReportedAndNothingElseIsDeleted() throws Exception {
        ScriptedDevice d = scripted(10, 11, 12, 14, 15);
        ObjectIdentifier made = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 9);
        d.answer(10, x -> {
            d.put(DEVICE, PropertyIdentifier.OBJECT_LIST, new BACnetValue.ValueList(List.of(
                    new BACnetValue.ObjectId(DEVICE), new BACnetValue.ObjectId(AV1), new BACnetValue.ObjectId(made))));
            throw new IllegalStateException("no answer"); // the device made the object, and its answer is lost
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(d.received).doesNotContain("11");
        assertThat(r.err()).contains("NOT RESTORED: device,6011 the new objects of the device",
                "analog-value,9. They were left");
        assertThat(check(JsonReader.readObject(r.out()), "create-by-type").get("outcome")).isEqualTo("fail");
    }

    private void breakAudit() {
        try (Stream<Path> s = Files.walk(site.state())) {
            for (Path a : s.filter(x -> x.getFileName().toString().equals("audit.jsonl") && Files.isRegularFile(x)).toList()) {
                Files.delete(a);
                Files.createDirectory(a);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void objects(ScriptedDevice d, ObjectIdentifier... more) {
        List<BACnetValue> l = new ArrayList<>(List.of(new BACnetValue.ObjectId(DEVICE), new BACnetValue.ObjectId(AV1)));
        for (ObjectIdentifier o : more) {
            l.add(new BACnetValue.ObjectId(o));
            d.put(o, PropertyIdentifier.OBJECT_IDENTIFIER, new BACnetValue.ObjectId(o));
        }
        d.put(DEVICE, PropertyIdentifier.OBJECT_LIST, new BACnetValue.ValueList(l));
    }

    @Test
    void anObjectThatNoAnswerNamedIsNeverDeleted() throws Exception {
        ScriptedDevice d = scripted(10, 11, 12, 14, 15);
        ObjectIdentifier nine = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 9);
        java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        d.answer(10, x -> {
            if (n.getAndIncrement() == 0) {
                return new byte[] {(byte) 0xC4, 0, (byte) 0x80, 0, 9}; // analog-value,9
            }
            objects(d, nine); // another client makes the object that the run asks for, and the answer is lost
            throw new IllegalStateException("no answer");
        });
        d.answer(11, x -> null);
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects");
        assertThat(d.received.stream().filter("11"::equals)).as("the deletion of the first object only").hasSize(1);
        assertThat(d.get(nine, PropertyIdentifier.OBJECT_IDENTIFIER)).as(r.err()).isNotNull();
        assertThat(check(JsonReader.readObject(r.out()), "create-by-identifier").get("outcome")).isEqualTo("fail");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(r.err()).contains("no answer named these new objects: analog-value,9. They were left");
        // The same, when the device refuses the repeated request.
        objects(d);
        d.remove(nine, PropertyIdentifier.OBJECT_IDENTIFIER);
        n.set(0);
        d.answer(10, x -> {
            if (n.getAndIncrement() == 0) {
                return new byte[] {(byte) 0xC4, 0, (byte) 0x80, 0, 9};
            }
            objects(d, nine);
            return ScriptedDevice.REJECT;
        });
        CliRun refused = site.run("--yes", "probe-write", "6011", "--allow-objects");
        assertThat(refused.code()).as(refused.err()).isEqualTo(6);
        assertThat(JsonReader.readObject(refused.out()).get("notRestored").toString()).contains("analog-value,9");
    }

    @Test
    void aSecondObjectOfARepeatedRequestIsReported() throws Exception {
        ScriptedDevice d = scripted(10, 11, 12, 14, 15);
        d.answer(10, x -> {
            objects(d, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 8)); // of the first request, whose answer was lost
            return new byte[] {(byte) 0xC4, 0, (byte) 0x80, 0, 9};
        });
        d.answer(11, x -> null);
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(r.err()).contains("no answer named these new objects: analog-value,8. They were left");
    }

    @Test
    void aProcedureWhoseFirstAnswerIsLostIsEnded() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        int[] lost = {2};
        d.answer(20, x -> {
            int s = x[1];
            states.add(s);
            d.backupState(s == 2 ? 3 : s == 4 ? 4 : 0);
            if (s == lost[0]) {
                throw new IllegalStateException("the answer is lost");
            }
            return null;
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(states).startsWith(2).endsWith(3);
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("backup fail");
        states.clear();
        CliRun command = site.run("--yes", "backup", "6011", "--dir", dir.resolve("set").toString());
        assertThat(command.code()).as(command.err()).isNotZero();
        assertThat(states).startsWith(2).endsWith(3);
        states.clear();
        lost[0] = 4;
        CliRun restore = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(restore.code()).as(restore.err()).isEqualTo(6);
        assertThat(states).startsWith(2, 3, 4).endsWith(6);
        assertThat(restore.err()).contains("NOT RESTORED: device,6011 the configuration");
        // The device never got start-backup, and says so: there is nothing to report as not restored.
        d.answer(20, x -> {
            if (x[1] == 2) {
                throw new IllegalStateException("lost");
            }
            return ScriptedDevice.REJECT;
        });
        assertThat(site.run("--yes", "probe-write", "6011", "--backup").code()).isZero();
        d.backupState(3);
        CliRun stays = site.run("--yes", "probe-write", "6011", "--backup");
        assertThat(stays.code()).as(stays.err()).isEqualTo(6);
        assertThat(stays.err()).contains("NOT RESTORED: device,6011 the backup state");
    }

    @Test
    void aRefusedStartOfADeviceThatIsNotIdleIsReported() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        d.answer(20, x -> {
            states.add((int) x[1]);
            d.backupState(3); // it executed the first request, and refuses the repeated one
            return ScriptedDevice.REJECT;
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restart");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(states).as("nothing ends the procedure of another client").containsExactly(2);
        assertThat(r.err()).contains("NOT RESTORED: device,6011 the backup state", "refused start-backup, and is in");
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("backup fail", "restart not-applicable");
        d.backupState(0);
        d.answer(20, x -> {
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : 0);
            return x[1] == 4 ? ScriptedDevice.REJECT : null;
        });
        CliRun restore = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(restore.code()).as(restore.err()).isEqualTo(6);
        assertThat(restore.err()).contains("NOT RESTORED: device,6011 the configuration", "refused start-restore");
        assertThat(outcomes(JsonReader.readObject(restore.out()))).containsExactly("backup pass", "restore fail");
    }

    @Test
    void ctrlCWaitsForTheAnswerOfEndRestore() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        d.answer(20, x -> {
            states.add((int) x[1]);
            if (x[1] == 5) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : 0);
            return null;
        });
        TestSite.Running run = site.start("--yes", "probe-write", "6011", "--backup", "--restore");
        long end = System.nanoTime() + 20_000_000_000L;
        while (!states.contains(5) && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        run.interrupt();
        CliRun r = run.end();
        assertThat(states).as(r.err()).containsExactly(2, 3, 4, 5);
        assertThat(JsonReader.readObject(r.out())).containsEntry("notRestored", List.of());
    }

    @Test
    void anEndRestoreWithoutAnAnswerIsDoneWhenTheDeviceIsIdle() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        d.answer(20, x -> {
            states.add((int) x[1]);
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : 0);
            if (x[1] == 5) {
                throw new IllegalStateException("the answer is lost");
            }
            return null;
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(states).doesNotContain(6);
        assertThat(audit().lines().filter(l -> l.contains("end-restore"))).singleElement().asString()
                .contains("\"result\":\"timeout\"");
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("backup pass", "restore pass");
    }

    @Test
    void aRestoreThatFailsAfterItsEndIsReported() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        int[] last = {6}; // restore-failure
        d.answer(20, x -> {
            states.add((int) x[1]);
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : x[1] == 5 ? last[0] : 0);
            return null;
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restore", "--restart");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(states).as("no abort-restore after end-restore, and no restart").containsExactly(2, 3, 4, 5);
        assertThat(r.err()).contains("NOT RESTORED: device,6011 the configuration", "reported a failure of the restore",
                "Use bacnet restore with the backup in");
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("backup pass", "restore fail",
                "restart not-applicable");
        // Ctrl+C when the device still works after end-restore.
        states.clear();
        d.backupState(0);
        last[0] = 4;
        site.directory(java.nio.file.Files.createDirectory(dir.resolve("second")));
        TestSite.Running run = site.start("--yes", "probe-write", "6011", "--backup", "--restore");
        long end = System.nanoTime() + 20_000_000_000L;
        while (!states.contains(5) && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        Thread.sleep(200); // the command waits for idle
        run.interrupt();
        CliRun stopped = run.end();
        assertThat(stopped.code()).as(stopped.err()).isEqualTo(6);
        assertThat(states).containsExactly(2, 3, 4, 5);
        assertThat(stopped.err()).contains("not idle again after end-restore", "report written")
                .doesNotContain("the report is not written");
    }

    @Test
    void aDeviceThatRestartsAfterEndRestoreIsAwaited() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        java.util.concurrent.atomic.AtomicInteger silent = new java.util.concurrent.atomic.AtomicInteger();
        d.answer(20, x -> {
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : 0);
            if (x[1] == 5) {
                silent.set(2);
            }
            return null;
        });
        d.onRead(p -> {
            if (p == PropertyIdentifier.BACKUP_AND_RESTORE_STATE.value() && silent.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new IllegalStateException("the device restarts");
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(silent).hasValue(0);
        assertThat(outcomes(JsonReader.readObject(r.out()))).containsExactly("backup pass", "restore pass");
    }

    @Test
    void aFailureThatTheDeviceClearsAtOnceIsReported() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger(-1);
        d.answer(20, x -> {
            d.backupState(x[1] == 2 ? 3 : x[1] == 4 ? 4 : x[1] == 5 ? 6 : 0);
            reads.set(x[1] == 5 ? 0 : -1);
            return null;
        });
        d.onRead(p -> {
            if (p == PropertyIdentifier.BACKUP_AND_RESTORE_STATE.value() && reads.get() >= 0 && reads.getAndIncrement() > 0) {
                d.backupState(0);
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restore");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(JsonReader.readObject(r.out()).get("notRestored").toString()).contains("probe-write-backup-6011-",
                "reported a failure of the restore");
    }

    @Test
    void anEndBackupWithoutAnAuditLineStopsTheRun() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        List<Integer> states = new java.util.concurrent.CopyOnWriteArrayList<>();
        d.answer(20, x -> {
            states.add((int) x[1]);
            d.backupState(x[1] == 2 ? 5 : 0); // the backup fails in the device
            if (x[1] == 3) {
                breakAudit();
            }
            return null;
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restart");
        assertThat(r.code()).as(r.err()).isEqualTo(1);
        assertThat(states).as("no restart").containsExactly(2, 3);
    }

    @Test
    void aBackupWhoseEndHasNoAuditLineHasExitCode1() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 20).file(1, CONFIG);
        d.answer(20, x -> {
            d.backupState(x[1] == 2 ? 3 : 0);
            if (x[1] == 3) {
                breakAudit();
            }
            return null;
        });
        CliRun r = site.run("--yes", "backup", "6011", "--dir", dir.resolve("set").toString());
        assertThat(r.code()).as(r.err()).isEqualTo(1);
        assertThat(dir.resolve("set").resolve("backup.json")).exists();
    }

    @Test
    void anAuditTrailThatFailsEndsTheBackupAndStopsTheClockChecks() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15, 17, 20, 32, 36).file(1, CONFIG);
        d.onRead(p -> {
            if (p == PropertyIdentifier.BACKUP_PREPARATION_TIME.value()) {
                breakAudit();
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--backup", "--restart");
        assertThat(r.code()).as(r.err()).isEqualTo(1);
        assertThat(d.backupState()).as(r.err()).isZero();
        assertThat(d.received).contains("reinit 2", "reinit 3").doesNotContain("reinit 1");
    }

    @Test
    void anAuditTrailThatFailsStopsTheClockChecks() throws Exception {
        ScriptedDevice d = scripted(12, 14, 15, 17, 32, 36);
        d.answer(17, x -> null);
        d.onRead(p -> {
            if (p == PropertyIdentifier.LOCAL_TIME.value()) {
                breakAudit();
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--time-sync", "--communication-control");
        assertThat(r.code()).as(r.err()).isEqualTo(1);
        assertThat(d.received).contains("utc-time-synchronization").doesNotContain("time-synchronization", "17");
    }

    @Test
    void theFileAndTheWeekOfAnotherClientStay() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15).file(1, CONFIG);
        BACnetValue week = new BACnetValue.ValueList(java.util.Collections.nCopies(7, (BACnetValue)
                new BACnetValue.Constructed(0, List.of())));
        BACnetValue newer = new BACnetValue.ValueList(java.util.Collections.nCopies(7, (BACnetValue)
                new BACnetValue.Constructed(0, List.of(new BACnetValue.Time(7, 0, 0, 0), new BACnetValue.Real(21f)))));
        d.put(SCHEDULE, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Heating"));
        d.put(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, week);
        d.onRead(p -> { // after the reads of the plan
            if (p == PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED.value()) {
                d.file(1, new byte[] {1, 2, 3});
                d.put(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, newer);
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects", "--allow-file", "--object", "file:1",
                "--object", "schedule:1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(d.content(1)).containsExactly(1, 2, 3);
        assertThat(d.get(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE)).isEqualTo(newer);
        assertThat(d.received).doesNotContain("7", "15");
        assertThat(outcomes(JsonReader.readObject(r.out()))).contains("write-file not-applicable",
                "schedule-week not-applicable", "schedule-day not-applicable");
    }

    @Test
    void aDeviceThatCreatesNothingIsNotAtFault() throws Exception {
        CliRun r = site.run("--yes", "probe-write", "6001", "--allow-objects");
        assertThat(r.code()).as(r.err()).isIn(0, 5);
        ScriptedDevice d = scripted(10, 11, 12, 14, 15);
        d.answer(10, x -> new byte[] {0}); // an answer that does not decode
        CliRun bad = site.run("--yes", "probe-write", "6011", "--allow-objects");
        assertThat(bad.code()).as(bad.err()).isZero();
        assertThat(check(JsonReader.readObject(bad.out()), "create-by-type").get("outcome")).isEqualTo("fail");
        assertThat(check(JsonReader.readObject(bad.out()), "delete-object").get("outcome")).isEqualTo("not-applicable");
    }

    @Test
    void aWeekThatTheDeviceDamagesIsWrittenBack() throws Exception {
        ScriptedDevice d = scripted(12, 14, 15);
        List<BACnetValue> week = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            week.add(new BACnetValue.Constructed(0, List.of(new BACnetValue.Time(7, i, 0, 0), new BACnetValue.Real(21f))));
        }
        BACnetValue before = new BACnetValue.ValueList(week);
        d.put(SCHEDULE, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Heating"));
        d.put(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, before);
        // The scripted device ignores the array index: one day replaces the whole week.
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects", "--object", "schedule:1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(check(JsonReader.readObject(r.out()), "schedule-day").get("outcome")).isEqualTo("fail");
        assertThat(check(JsonReader.readObject(r.out()), "create-by-type").get("outcome")).isEqualTo("not-applicable");
        assertThat(d.get(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE)).isEqualTo(before);
        d.onWrite(w -> w.value().equals(before) ? ScriptedDevice.APPLY : 42);
        assertThat(check(JsonReader.readObject(site.run("--yes", "probe-write", "6011", "--allow-objects", "--object",
                "schedule:1").out()), "schedule-day").get("outcome")).isEqualTo("variant");
        d.onWrite(w -> w.value().equals(before) ? ScriptedDevice.APPLY : ScriptedDevice.SILENT);
        assertThat(check(JsonReader.readObject(site.run("--yes", "probe-write", "6011", "--allow-objects", "--object",
                "schedule:1").out()), "schedule-day").toString()).contains("outcome=fail", "no usable answer");
    }

    @Test
    void aDestinationThatStaysIsTakenOutWithAWriteOfTheList() throws Exception {
        ScriptedDevice d = scripted(8, 9, 12, 14, 15);
        d.put(NC, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Class"));
        d.put(NC, PropertyIdentifier.RECIPIENT_LIST, new BACnetValue.ValueList(List.of()));
        ProbeObjectChecks.Notifier n = ProbeObjectChecks.Notifier.of(NC, new BACnetValue.ValueList(List.of()));
        BACnetValue added = com.monindo.protocol.bacnet.type.Datatypes.listOf(Destination.TYPE).encode(List.of(n.entry()));
        d.answer(8, x -> {
            d.put(NC, PropertyIdentifier.RECIPIENT_LIST, added);
            return null;
        });
        d.answer(9, x -> null); // says yes, and removes nothing
        CliRun r = site.run("--yes", "probe-write", "6011", "--allow-objects", "--object", "nc:1");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(check(report, "add-list-element").get("outcome")).isEqualTo("pass");
        assertThat(check(report, "remove-list-element").toString()).contains("outcome=fail", "still in the list");
        d.onWrite(w -> 40);
        CliRun left = site.run("--yes", "probe-write", "6011", "--allow-objects", "--object", "nc:1");
        assertThat(left.code()).as(left.err()).isEqualTo(6);
        assertThat(left.err()).contains("NOT RESTORED: notification-class,1 a destination in recipient-list");
    }

    @Test
    void aFileThatTheDeviceDamagesGetsItsContentBack() throws Exception {
        ScriptedDevice d = scripted(6, 7, 12, 14, 15).file(1, CONFIG).recordFile(2, List.of(new byte[] {1},
                new byte[] {2, 3}));
        CliRun ok = site.run("--yes", "probe-write", "6011", "--allow-file", "--object", "file:1", "--object", "file:2");
        assertThat(outcomes(JsonReader.readObject(ok.out()))).as(ok.err()).containsExactly("write-file pass");
        assertThat(d.content(1)).isEqualTo(CONFIG);
        assertThat(d.records(2)).hasSize(2);
        // The device damages the first write only.
        java.util.concurrent.atomic.AtomicInteger writes = new java.util.concurrent.atomic.AtomicInteger();
        d.answer(7, x -> {
            d.file(1, writes.getAndIncrement() == 0 ? new byte[] {9} : CONFIG);
            return new byte[] {0x09, 0};
        });
        CliRun bad = site.run("--yes", "probe-write", "6011", "--allow-file", "--object", "file:1");
        assertThat(bad.code()).as(bad.err()).isZero();
        assertThat(outcomes(JsonReader.readObject(bad.out()))).containsExactly("write-file fail");
        assertThat(d.content(1)).isEqualTo(CONFIG);
        assertThat(site.run("--yes", "probe-write", "6011", "--allow-file", "--object", "file:9").code()).isNotZero();
    }

    @Test
    void theOptionsAreCheckedAndTheDryRunSendsNothing() throws Exception {
        ScriptedDevice d = scripted(6, 7, 8, 9, 10, 11, 12, 14, 15, 17, 20, 32, 36).file(1, CONFIG);
        assertThat(site.run("--yes", "probe-write", "6011", "--restore").code()).isEqualTo(2);
        assertThat(site.run("--yes", "probe-write", "6011", "--allow-file").code()).isEqualTo(2);
        assertThat(site.run("--yes", "probe-write", "6011", "--object", "file:1").err()).contains("give --allow-file");
        assertThat(site.run("--yes", "probe-write", "6011", "--object", "nc:1").err()).contains("give --allow-objects");
        assertThat(site.run("--read-only", "probe-write", "6011", "--restart").code()).isEqualTo(5);
        CliRun dry = site.onTerminal("--dry-run", "probe-write", "6011", "--allow-objects", "--allow-file", "--object",
                "file:1", "--time-sync", "--communication-control", "--backup", "--restore", "--restart");
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("create an object of type analog-value", "delete each object that this run created",
                "write the same 18 octets back to file,1", "UTC time synchronization", "enable",
                "reinitialize: start-backup", "reinitialize: end-restore", "reinitialize: warmstart");
        assertThat(d.received).doesNotContain("7", "8", "9", "10", "11", "15", "17", "20", "time-synchronization",
                "utc-time-synchronization");
        CliRun none = site.run("--yes", "probe-write", "6011", "--object", "file:1", "--allow-file", "--acknowledge", "av:1");
        assertThat(none.code()).isNotZero();
    }
}
