package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.safety.AuditTrail;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.DeviceControlPolicy;
import com.monindo.protocol.bacnet.server.FileWritePolicy;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.server.ObjectManagementPolicy;
import com.monindo.protocol.bacnet.server.RemoteDeviceControl;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The device tools: schedule, file, create, delete, dcc, reinit, trend, alarms, ack, audit log and undo. */
class DeviceToolsTest {

    private static final int OTHER = 6002;
    private static final int SCRIPTED = 6003;
    private static final ObjectIdentifier SCHEDULE = new ObjectIdentifier(ObjectType.SCHEDULE, 1);
    private static final ObjectIdentifier FILE = new ObjectIdentifier(ObjectType.FILE, 1);
    private static final ObjectIdentifier LOG = new ObjectIdentifier(ObjectType.TREND_LOG, 1);
    private static final ObjectIdentifier ROOM = new ObjectIdentifier(ObjectType.TREND_LOG_MULTIPLE, 1);
    private static final ObjectIdentifier AV2 = new ObjectIdentifier(ObjectType.ANALOG_VALUE, 2);
    private static final ObjectIdentifier AV1 = new ObjectIdentifier(ObjectType.ANALOG_VALUE, 1);

    @TempDir
    Path dir;

    private TestSite site;
    private BACnetServer other;
    private final List<RemoteDeviceControl.Reinitialize> reinits = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir);
        other = site.addDevice(OTHER, (byte) 2, "Air handler", b -> b
                .objectManagementPolicy(ObjectManagementPolicy.allowAll())
                .writePolicy(w -> !w.property().property().equals(PropertyIdentifier.FILE_SIZE)) // as many devices do
                .fileWritePolicy(FileWritePolicy.allowAll())
                .deviceControlPolicy(DeviceControlPolicy.allowAll())
                .deviceControlPassword("s3cret-pass".toCharArray())
                .reinitializeHandler(reinits::add)

                .alarmAcknowledgementPolicy(AlarmAcknowledgementPolicy.allowAll()),
                LocalObject.file(1, "Config").content("line one\nline two\n".getBytes(StandardCharsets.UTF_8))
                        .maxFileSize(4096).build(),
                LocalObject.trendLog(1, "Supply log").bufferSize(50).build(),
                LocalObject.trendLogMultiple(1, "Room log").logMember(AV1, PropertyIdentifier.PRESENT_VALUE)
                        .logMember(AV2, PropertyIdentifier.PRESENT_VALUE).build(),
                LocalObject.analogValue(2, "Setpoint").presentValue(5f).writable().build(),
                LocalObject.analogValue(1, "Alarm point").eventReporting(LocalObject.EventReporting.alarm(1,
                        EventType.OUT_OF_RANGE, 100)).build());
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private List<Map<String, Object>> audit() throws Exception {
        Path f = site.state().resolve(AuditTrail.FILE);
        List<Map<String, Object>> out = new ArrayList<>();
        if (Files.exists(f)) {
            for (String l : Files.readAllLines(f)) {
                out.add(JsonReader.readObject(l));
            }
        }
        return out;
    }

    private ScriptedDevice scripted() throws Exception {
        ScriptedDevice d = site.addScripted(SCRIPTED, (byte) 3);
        List<BACnetValue> week = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            week.add(i < 5 ? new BACnetValue.Constructed(0, List.of(
                    new BACnetValue.Time(7, 0, 0, 0), new BACnetValue.Real(21f),
                    new BACnetValue.Time(18, 30, 0, 0), new BACnetValue.Null()))
                    : new BACnetValue.Constructed(0, List.of()));
        }
        d.put(SCHEDULE, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Heating"));
        d.put(SCHEDULE, PropertyIdentifier.WEEKLY_SCHEDULE, new BACnetValue.ValueList(week));
        d.put(SCHEDULE, PropertyIdentifier.EXCEPTION_SCHEDULE, new BACnetValue.ValueList(List.of()));
        d.put(SCHEDULE, PropertyIdentifier.SCHEDULE_DEFAULT, new BACnetValue.Real(16f));
        d.put(SCHEDULE, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(16f));
        return d;
    }

    @Test
    void scheduleShowWritesTheTextThatSetReads() throws Exception {
        scripted();
        CliRun r = site.onTerminal("schedule", "show", Integer.toString(SCRIPTED), "schedule,1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("# schedule,1 of device 6003: Heating", "value-type: real",
                "  monday: [\"07:00 21\", \"18:30 null\"]", "  sunday: []", "exceptions: []");
        CliRun j = site.run("schedule", "show", Integer.toString(SCRIPTED), "schedule,1");
        assertThat(j.code()).as(j.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(j.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/schedule/1").containsEntry("valueType", "real");
    }

    @Test
    void scheduleSetShowsTheDifferenceAndWritesOnlyWhatChanged() throws Exception {
        ScriptedDevice d = scripted();
        String show = site.onTerminal("schedule", "show", Integer.toString(SCRIPTED), "schedule,1").out();
        Path file = dir.resolve("heating.yaml");
        Files.writeString(file, show.replace("  monday: [\"07:00 21\", \"18:30 null\"]",
                "  monday: [\"06:30 22.5\", \"18:30 null\"]").replace("exceptions: []", "exceptions:\n"
                + "  - date: \"2026-12-25\"\n    priority: 10\n    times: [\"00:00 16\"]\n"
                + "  - week-n-day: \"*,*,7\"\n    priority: 12\n    times: []\n"
                + "  - from: \"****-07-14\"\n    to: \"****-08-15\"\n    priority: 16\n    times: [\"08:00 18\"]\n"
                + "  - calendar: calendar,2\n    priority: 9\n    times: []"));
        CliRun dry = site.onTerminal("--dry-run", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1",
                file.toString());
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("-   monday: [\"07:00 21\", \"18:30 null\"]",
                "+   monday: [\"06:30 22.5\", \"18:30 null\"]", "dry run, not sent: weekly-schedule");
        assertThat(d.received).doesNotContain("15");
        CliRun set = site.run("--yes", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1",
                file.toString());
        assertThat(set.code()).as(set.err()).isZero();
        assertThat(JsonReader.readObject(set.out())).containsEntry("sent", true);
        String after = site.onTerminal("schedule", "show", Integer.toString(SCRIPTED), "schedule,1").out();
        assertThat(after).contains("  monday: [\"06:30 22.5\", \"18:30 null\"]", "  - date: \"2026-12-25\"",
                "  - week-n-day: \"*,*,7\"", "  - from: \"****-07-14\"", "  - calendar: calendar,2");
        assertThat(audit()).hasSize(2).allSatisfy(l -> assertThat(l).containsEntry("command", "schedule set")
                .containsEntry("result", "ok"));
        CliRun again = site.run("--yes", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1",
                dir.resolve("heating.yaml").toString());
        assertThat(again.code()).isZero();
        assertThat(again.err()).contains("Nothing was sent");
        assertThat(audit()).hasSize(2);
    }

    @Test
    void scheduleSetRefusesAFileThatIsNotValid() throws Exception {
        scripted();
        Path file = dir.resolve("bad.yaml");
        Files.writeString(file, "value-type: real\nweekly:\n  monday: [\"25:00 1\"]\n");
        CliRun r = site.run("--yes", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1", file.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("not a time");
        Files.writeString(file, "value-type: real\nweekly:\n  funday: []\n");
        assertThat(site.run("--yes", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1", file.toString())
                .code()).isEqualTo(2);
        Files.writeString(file, "value-type: real\n");
        assertThat(site.run("--yes", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1", file.toString())
                .err()).contains("neither weekly nor exceptions");
        assertThat(site.run("schedule", "show", Integer.toString(TestSite.DEVICE), "analog-input,1").code())
                .isEqualTo(2);
    }

    @Test
    void scheduleSetIsRefusedInReadOnlyMode() throws Exception {
        ScriptedDevice d = scripted();
        Path file = dir.resolve("s.yaml");
        Files.writeString(file, "value-type: real\nexceptions: []\n");
        CliRun r = site.run("--read-only", "schedule", "set", Integer.toString(SCRIPTED), "schedule,1",
                file.toString());
        assertThat(r.code()).isEqualTo(5);
        assertThat(d.received).isEmpty();
    }

    @Test
    void fileGetAndPutCopyTheOctets() throws Exception {
        Path local = dir.resolve("config.bin");
        CliRun get = site.run("file", "get", Integer.toString(OTHER), "file,1", local.toString());
        assertThat(get.code()).as(get.err()).isZero();
        assertThat(Files.readString(local)).isEqualTo("line one\nline two\n");
        assertThat(JsonReader.readObject(get.out())).containsEntry("schema", "bacnet-cli/file-get/1");
        assertThat(site.run("file", "get", Integer.toString(OTHER), "file,1", local.toString()).code())
                .isEqualTo(2);
        Files.writeString(local, "new content, longer than the old content\n");
        CliRun put = site.run("--yes", "file", "put", Integer.toString(OTHER), "file,1", local.toString());
        assertThat(put.code()).as(put.err()).isZero();
        assertThat(put.err()).contains("replaces all of it");
        Path back = dir.resolve("back.bin");
        assertThat(site.run("file", "get", Integer.toString(OTHER), "file,1", back.toString()).code()).isZero();
        assertThat(Files.readString(back)).isEqualTo("new content, longer than the old content\n");
        Files.writeString(local, "short\n");
        CliRun shorter = site.run("--yes", "file", "put", Integer.toString(OTHER), "file,1", local.toString());
        assertThat(shorter.code()).isEqualTo(4);
        assertThat(shorter.err()).contains("Nothing was written");
        assertThat(audit()).extracting(l -> l.get("service")).containsExactly("atomic-write-file",
                "atomic-write-file");
        assertThat(audit().get(0)).containsEntry("result", "ok");
        assertThat(audit().get(1).get("result")).isNotEqualTo("ok");
        CliRun big = site.run("file", "get", Integer.toString(OTHER), "file,1", dir.resolve("x").toString(),
                "--max-size", "4");
        assertThat(big.code()).isEqualTo(6);
        assertThat(dir.resolve("x")).doesNotExist();
    }

    @Test
    void createAndDeleteGoThroughTheSafetyRules() throws Exception {
        CliRun dry = site.run("--dry-run", "create", Integer.toString(OTHER), "analog-value", "--instance", "7",
                "--name", "New point");
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(site.run("read", Integer.toString(OTHER), "analog-value,7", "object-name").code()).isNotZero();
        CliRun create = site.run("--yes", "create", Integer.toString(OTHER), "analog-value", "--instance", "7",
                "--name", "New point");
        assertThat(create.code()).as(create.err()).isZero();
        assertThat(JsonReader.readObject(create.out())).containsEntry("created", "analog-value,7");
        assertThat(site.run("read", Integer.toString(OTHER), "analog-value,7", "object-name").out())
                .contains("New point");
        CliRun delete = site.run("--yes", "delete", Integer.toString(OTHER), "analog-value,7");
        assertThat(delete.code()).as(delete.err()).isZero();
        assertThat(site.run("read", Integer.toString(OTHER), "analog-value,7", "object-name").code()).isNotZero();
        assertThat(audit()).extracting(l -> l.get("service")).containsExactly("create-object", "delete-object");
        assertThat(site.run("--read-only", "delete", Integer.toString(OTHER), "analog-value,1").code())
                .isEqualTo(5);
    }

    @Test
    void dccAndReinitTakeThePasswordFromTheEnvironmentAndNeverShowIt() throws Exception {
        site.env("BACNET_DEVICE_PASSWORD", "s3cret-pass");
        CliRun dcc = site.run("--yes", "dcc", Integer.toString(OTHER), "disable-initiation", "--duration", "5");
        assertThat(dcc.code()).as(dcc.err()).isZero();
        CliRun en = site.run("--yes", "dcc", Integer.toString(OTHER), "enable");
        assertThat(en.code()).as(en.err()).isZero();
        CliRun reinit = site.run("--yes", "reinit", Integer.toString(OTHER), "warmstart");
        assertThat(reinit.code()).as(reinit.err()).isZero();
        assertThat(reinits).hasSize(1);
        String all = dcc.out() + dcc.err() + en.out() + reinit.out() + reinit.err()
                + Files.readString(site.state().resolve(AuditTrail.FILE));
        assertThat(all).doesNotContain("s3cret-pass");
        assertThat(audit()).extracting(l -> (Object) ((Map<?, ?>) l.get("request")).get("password"))
                .containsOnly("environment");
        site.env("BACNET_DEVICE_PASSWORD", "wrong");
        CliRun refused = site.run("--yes", "reinit", Integer.toString(OTHER), "warmstart");
        assertThat(refused.code()).isEqualTo(4);
        assertThat(refused.err()).contains("password-failure").doesNotContain("wrong");
        site.env("BACNET_DEVICE_PASSWORD", "x".repeat(21));
        assertThat(site.run("--yes", "reinit", Integer.toString(OTHER), "warmstart").code()).isEqualTo(2);
    }

    @Test
    void trendReadsTheRecordsInPagesAsCsv() throws Exception {
        Instant t = Instant.parse("2026-12-21T08:00:00Z");
        for (int i = 0; i < 30; i++) {
            other.logRecord(LOG, t.plusSeconds(60L * i), new BACnetValue.Real(20f + i / 10f));
        }
        CliRun r = site.run("--output", "csv", "trend", Integer.toString(OTHER), "trend-log,1");
        assertThat(r.code()).as(r.err()).isZero();
        List<String> lines = r.out().lines().toList();
        assertThat(lines.get(0)).isEqualTo("time,kind,value,flags");
        assertThat(lines).hasSize(31);
        CliRun last = site.run("trend", Integer.toString(OTHER), "trend-log,1", "--last", "5");
        assertThat(last.code()).as(last.err()).isZero();
        assertThat((List<?>) JsonReader.readObject(last.out()).get("records")).hasSize(5);
        CliRun limited = site.run("trend", Integer.toString(OTHER), "trend-log,1", "--limit", "10");
        assertThat(limited.code()).isEqualTo(6);
        CliRun member = site.run("trend", Integer.toString(OTHER), "trend-log,1", "--member", "1");
        assertThat(member.code()).isEqualTo(2);
        assertThat(member.err()).contains("for a trend log multiple");
    }

    @Test
    void trendOfALogOfSeveralValuesHasOneColumnForEachMember() throws Exception {
        Instant t = Instant.parse("2026-12-21T08:00:00Z");
        for (int i = 0; i < 3; i++) {
            other.logRecord(ROOM, t.plusSeconds(60L * i), List.of(new BACnetValue.Real(20f + i),
                    new BACnetValue.Real(5f)));
        }
        CliRun csv = site.run("--output", "csv", "trend", Integer.toString(OTHER), "trend-log-multiple,1");
        assertThat(csv.code()).as(csv.err()).isZero();
        List<String> lines = csv.out().lines().toList();
        assertThat(lines.get(0)).isEqualTo("time,kind,\"analog-value,1\",\"analog-value,2\"");
        assertThat(lines).hasSize(4);
        assertThat(lines.get(3)).endsWith(",values,22,5");

        CliRun table = site.run("--output", "table", "trend", Integer.toString(OTHER), "trend-log-multiple,1");
        assertThat(table.out()).contains("TIME", "analog-value,1", "analog-value,2", "22");

        Map<String, Object> json = JsonReader.readObject(site.run("--output", "json", "trend", Integer.toString(OTHER),
                "trend-log-multiple,1").out());
        assertThat(json.get("members")).isEqualTo(List.of("analog-value,1", "analog-value,2"));
        assertThat((List<?>) ((Map<?, ?>) ((List<?>) json.get("records")).get(0)).get("values")).hasSize(2);

        CliRun one = site.run("--output", "csv", "trend", Integer.toString(OTHER), "trend-log-multiple,1", "--member",
                "1");
        assertThat(one.out().lines().toList().get(0)).isEqualTo("time,kind,value,flags");
        Path replay = Files.writeString(dir.resolve("member.csv"), one.out());
        assertThat(com.monindo.protocol.bacnet.cli.sim.Replay.values(replay)).hasSize(3);
        CliRun none = site.run("trend", Integer.toString(OTHER), "trend-log-multiple,1", "--member", "3");
        assertThat(none.code()).isEqualTo(2);
        assertThat(none.err()).contains("has members 1 to 2");
    }

    @Test
    void alarmsListsTheEventsAndAckAcknowledgesThem() throws Exception {
        other.setEventState(AV1, EventState.HIGH_LIMIT, Instant.parse("2026-12-21T09:00:00Z"));
        CliRun r = site.run("alarms", Integer.toString(OTHER));
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("analog-value,1", "high-limit");
        CliRun ack = site.run("--yes", "ack", Integer.toString(OTHER), "analog-value,1", "to-offnormal");
        assertThat(ack.code()).as(ack.err()).isZero();
        CliRun again = site.run("--yes", "ack", Integer.toString(OTHER), "analog-value,1", "to-offnormal");
        assertThat(again.code()).isZero();
        assertThat(again.err()).contains("is acknowledged already");
        assertThat(audit()).singleElement().satisfies(l -> assertThat(l).containsEntry("service",
                "acknowledge-alarm"));
    }

    @Test
    void auditLogShowsTheLinesAndUndoTakesBackASession() throws Exception {
        assertThat(site.run("--yes", "write", Integer.toString(TestSite.DEVICE), "analog-output,1", "42",
                "--priority", "8").code()).isZero();
        assertThat(site.run("--yes", "write", Integer.toString(TestSite.DEVICE), "analog-input,1", "true",
                "--property", "out-of-service").code()).isZero();
        CliRun log = site.run("audit", "log");
        assertThat(log.code()).as(log.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(log.out());
        assertThat((List<?>) doc.get("entries")).hasSize(2);
        CliRun table = site.onTerminal("audit", "log", "--last", "1");
        assertThat(table.out()).contains("analog-input,1").doesNotContain("analog-output,1");
        assertThat(site.run("audit", "log", "--last", "0").code()).isEqualTo(2);
        String firstSession = (String) audit().get(0).get("session");
        CliRun dry = site.run("--dry-run", "undo", "--session", firstSession);
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(((BACnetValue.Real) site.server().presentValue(new ObjectIdentifier(ObjectType.ANALOG_OUTPUT,
                1))).value()).isEqualTo(42f);
        CliRun undo = site.run("--yes", "undo", "--session", firstSession);
        assertThat(undo.code()).as(undo.err()).isZero();
        assertThat(((BACnetValue.Real) site.server().presentValue(new ObjectIdentifier(ObjectType.ANALOG_OUTPUT,
                1))).value()).isEqualTo(0f);
        CliRun lastUndo = site.run("--yes", "undo");
        assertThat(lastUndo.code()).as(lastUndo.err()).isZero();
        assertThat(site.run("read", Integer.toString(TestSite.DEVICE), "analog-input,1", "out-of-service").out())
                .contains("false");
        CliRun nothing = site.run("--yes", "undo", "--session", firstSession);
        assertThat(nothing.code()).isEqualTo(6);
        assertThat(nothing.err()).contains("holds another value now");
        assertThat(audit()).extracting(l -> l.get("command")).containsExactly("write", "write", "undo", "undo");
    }

    /** Puts the last lines of the audit trail in one session. */
    private void oneSession(String id, int count) throws Exception {
        Path f = site.state().resolve(AuditTrail.FILE);
        List<String> lines = new ArrayList<>(Files.readAllLines(f));
        for (int i = lines.size() - count; i < lines.size(); i++) {
            lines.set(i, lines.get(i).replaceAll("\"session\":\"[^\"]+\"", "\"session\":\"" + id + "\""));
        }
        Files.write(f, lines);
    }

    private void write(String object, String value, String... options) {
        List<String> args = new ArrayList<>(List.of("--yes", "write", Integer.toString(OTHER), object, value));
        args.addAll(List.of(options));
        CliRun r = site.run(args.toArray(String[]::new));
        assertThat(r.code()).as(r.err()).isZero();
    }

    private float otherValue(ObjectType type, int instance) {
        return ((BACnetValue.Real) other.presentValue(new ObjectIdentifier(type, instance))).value();
    }

    @Test
    void undoSendsOneWriteStraightToTheValueBeforeTheSession() throws Exception {
        write("analog-value,2", "6");
        write("analog-value,2", "7");
        write("analog-output,1", "10", "--priority", "8");
        write("analog-output,1", "20", "--priority", "8");
        oneSession("one", 4);
        CliRun undo = site.run("--yes", "undo", "--session", "one");
        assertThat(undo.code()).as(undo.err()).isZero();
        assertThat(otherValue(ObjectType.ANALOG_VALUE, 2)).isEqualTo(5f);
        assertThat(otherValue(ObjectType.ANALOG_OUTPUT, 1)).isZero();
        assertThat(audit()).hasSize(6);

        // A session that ends where it started needs no write.
        write("analog-value,2", "6");
        write("analog-value,2", "5");
        oneSession("two", 2);
        CliRun none = site.run("--yes", "undo", "--session", "two");
        assertThat(none.code()).as(none.err()).isZero();
        assertThat(none.err()).contains("Nothing was sent");
        assertThat(audit()).hasSize(8);

        // Someone wrote the first value of the session again: it is not a value of the session any more.
        write("analog-value,2", "6");
        write("analog-value,2", "7");
        oneSession("three", 2);
        write("analog-value,2", "6");
        CliRun changed = site.run("--yes", "undo", "--session", "three");
        assertThat(changed.code()).isEqualTo(6);
        assertThat(otherValue(ObjectType.ANALOG_VALUE, 2)).isEqualTo(6f);
    }

    @Test
    void timeSyncChecksTheDriftThenSendsTheTime() throws Exception {
        ScriptedDevice d = scripted().clockOffset(Duration.ofMinutes(-7));
        CliRun check = site.run("time-sync", Integer.toString(SCRIPTED), "--check");
        assertThat(check.code()).as(check.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(check.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/time-sync/1").containsEntry("check", true);
        Map<?, ?> row = (Map<?, ?>) ((List<?>) doc.get("devices")).get(0);
        assertThat(((Number) row.get("driftMs")).longValue()).isBetween(-430_000L, -410_000L);
        assertThat(d.received).doesNotContain("utc-time-synchronization", "time-synchronization");
        assertThat(site.run("--read-only", "time-sync", Integer.toString(SCRIPTED)).code()).isEqualTo(5);
        CliRun sync = site.run("--yes", "time-sync", Integer.toString(SCRIPTED));
        assertThat(sync.code()).as(sync.err()).isZero();
        assertThat(d.received).contains("utc-time-synchronization");
        assertThat(audit()).singleElement().satisfies(l -> assertThat(l).containsEntry("service",
                "utc-time-synchronization"));
        CliRun table = site.onTerminal("time-sync", Integer.toString(SCRIPTED), "--check");
        assertThat(table.code()).as(table.err()).isZero();
        CliRun local = site.run("--yes", "time-sync", Integer.toString(SCRIPTED), "--local");
        assertThat(local.code()).as(local.err()).isZero();
        assertThat(d.received).contains("time-synchronization");
        CliRun served = site.run("time-sync", Integer.toString(OTHER), "--check");
        assertThat(served.code()).as(served.err()).as("a device of the library gives its time").isZero();
        d.withoutClock();
        CliRun noClock = site.run("time-sync", Integer.toString(SCRIPTED), "--check");
        assertThat(noClock.code()).isEqualTo(4);
        assertThat(noClock.err()).contains("gives no Local_Date and Local_Time");
        assertThat(site.run("time-sync").code()).isEqualTo(2);
    }

    @Test
    void routersAndBbmdShowWorkWithoutRoutersAndCheckTheirArguments() throws Exception {
        CliRun r = site.run("routers", "--wait", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(JsonReader.readObject(r.out())).containsEntry("schema", "bacnet-cli/routers/1");
        assertThat((List<?>) JsonReader.readObject(r.out()).get("routers")).isEmpty();
        assertThat(site.run("routers", "--wait", "2m").code()).isEqualTo(2);
        assertThat(site.run("bbmd", "show", "not an address").code()).isEqualTo(2);
        assertThat(site.run("bbmd").code()).isEqualTo(2);
    }

    @Test
    void createReadsInitialValuesFromAFileAndDeleteNeedsAnExistingObject() throws Exception {
        Path props = dir.resolve("props.yaml");
        Files.writeString(props, "description: Made by a test\nout-of-service: true\n");
        CliRun create = site.run("--yes", "create", Integer.toString(OTHER), "analog-value", "--instance", "9",
                "--name", "From file", "--props", props.toString());
        assertThat(create.code()).as(create.err()).isZero();
        assertThat(site.run("read", Integer.toString(OTHER), "analog-value,9", "out-of-service").out())
                .contains("true");
        assertThat(site.run("--yes", "delete", Integer.toString(OTHER), "analog-value,99").code()).isNotZero();
        Files.writeString(props, "not-a-property: 1\n");
        assertThat(site.run("--yes", "create", Integer.toString(OTHER), "analog-value", "--props",
                props.toString()).code()).isEqualTo(2);
    }
}
