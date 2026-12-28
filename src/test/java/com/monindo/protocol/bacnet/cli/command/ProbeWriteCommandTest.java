package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.apdu.WriteGroupCodec;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet probe-write}: what it refuses, what it writes, and that the state from before comes back. */
class ProbeWriteCommandTest {

    private static final ObjectIdentifier AO = ObjectIdentifier.of(ObjectType.ANALOG_OUTPUT, 1);
    private static final ObjectIdentifier BO = ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 1);
    private static final ObjectIdentifier AV = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier CHANNEL = ObjectIdentifier.of(ObjectType.CHANNEL, 1);
    private static final BACnetValue NULL = BACnetValue.Null.INSTANCE;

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

    private ScriptedDevice scripted(ObjectIdentifier... objects) throws Exception {
        ScriptedDevice d = site.addScripted(6004, (byte) 4);
        ObjectIdentifier device = ObjectIdentifier.of(ObjectType.DEVICE, 6004);
        List<BACnetValue> list = new ArrayList<>(List.of(new BACnetValue.ObjectId(device)));
        for (ObjectIdentifier o : objects) {
            list.add(new BACnetValue.ObjectId(o));
            d.put(o, PropertyIdentifier.OBJECT_IDENTIFIER, new BACnetValue.ObjectId(o));
        }
        d.put(device, PropertyIdentifier.OBJECT_LIST, new BACnetValue.ValueList(list));
        return d;
    }

    private static int refuseIdentifier(ScriptedDevice.Write w) {
        return w.property() == PropertyIdentifier.OBJECT_IDENTIFIER.value() ? 40 : ScriptedDevice.APPLY;
    }

    @Test
    void withoutAnObjectItListsAndWritesNothing() throws Exception {
        ScriptedDevice d = scripted(AO, AV, CHANNEL);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.command(AO, 12, new BACnetValue.Real(5f));
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(1f));
        CliRun r = site.onTerminal("probe-write", "6004");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("analog-output,1", "Valve", "commandable, slot 8 empty", "slot 12",
                "not commandable, not sure", "writes to its members");
        assertThat(r.err()).contains("Nothing was sent. Choose objects that move no equipment",
                "bacnet probe-write 6004 --object analog-output,1 --priority 8 --dry-run");
        assertThat(d.received).doesNotContain("15", "16");
        assertThat(JsonReader.readObject(site.run("probe-write", "6004").out()))
                .containsEntry("schema", "bacnet-cli/probe-write-plan/1").containsEntry("sent", false);
    }

    @Test
    void eachWriteIsCheckedAndTakenBack() throws Exception {
        BACnetServer server = site.addDevice(6005, (byte) 5, "Bench", b -> b,
                LocalObject.analogValue(1, "Level").presentValue(3f).writable().build());
        Path file = dir.resolve("w.json");
        CliRun r = site.run("--yes", "probe-write", "6005", "--object", "ao:1", "--object", "bo:1", "--object", "msv:1",
                "--object", "av:1", "--object", "ai:1", "--priority", "8", "--file", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(report).containsEntry("schema", "bacnet-probe-write/1").containsEntry("notRestored", List.of());
        List<?> checks = (List<?>) report.get("checks");
        assertThat(checks).extracting(c -> (Object) ((Map<?, ?>) c).get("check")).containsExactly("write-priority",
                "relinquish", "write-no-priority", "write-value", "write-value-priority", "write-wrong-datatype",
                "write-read-only", "write-multiple", "write-multiple-error", "write-group");
        for (Object c : checks) {
            assertThat(((Map<?, ?>) c).get("outcome")).as(c.toString()).isEqualTo(((Map<?, ?>) c).get("check")
                    .equals("write-group") ? "not-applicable" : "pass");
        }
        assertThat(check(report, "write-priority").get("facts").toString()).contains("objects=3");
        assertThat(check(report, "write-multiple-error").get("facts").toString()).contains("firstInEffect=true");
        assertThat(server.presentValue(AO)).isEqualTo(new BACnetValue.Real(0f));
        assertThat(server.presentValue(BO)).isEqualTo(new BACnetValue.Enumerated(0));
        assertThat(server.presentValue(AV)).isEqualTo(new BACnetValue.Real(3f));
        assertThat(Files.readString(file)).isEqualTo(r.out());
        assertThat(r.err()).contains("analog-output,1 (Valve): present value 0, the run writes 1 at priority 8 and "
                + "without a priority, then relinquishes it", "send it to dev@monindo.com", "The command did not send the report.");
        // Each write and each restore has its line.
        List<Map<String, Object>> audit = new ArrayList<>();
        try (Stream<Path> s = Files.walk(site.state())) {
            for (Path p : s.filter(x -> x.getFileName().toString().equals("audit.jsonl")).toList()) {
                for (String line : Files.readAllLines(p)) {
                    audit.add(JsonReader.readObject(line));
                }
            }
        }
        assertThat(audit).allMatch(l -> l.get("command").equals("probe-write"));
        assertThat(audit.stream().filter(l -> "write-property-multiple".equals(l.get("service")))).hasSize(2);
        // 3 objects x (priority, none), 2 with WritePropertyMultiple, then its error: each with a relinquish.
        assertThat(audit.stream().filter(l -> l.get("sent") instanceof Map<?, ?> m && "null".equals(m.get("type"))))
                .hasSize(3 * 2 + 2 + 1);
        assertThat(site.run("--yes", "probe-write", "6005", "--object", "ao:1", "--priority", "8", "--file",
                file.toString()).code()).isEqualTo(2);
    }

    @Test
    void whatIsNotSafeIsRefusedBeforeAnyWrite() throws Exception {
        ScriptedDevice d = scripted(AO, BO, AV, CHANNEL);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.commandable(BO, "Pump", new BACnetValue.Enumerated(0));
        d.command(AO, 9, new BACnetValue.Real(5f));
        d.put(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1), PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Real(1f));
        Files.createDirectories(site.sites());
        Files.writeString(site.sites().resolve("lab.yaml"), "default-priority: 8\n");
        record Case(int code, String says, List<String> args) {
        }
        for (Case c : List.of(
                new Case(2, "is commandable: give --priority", List.of("--object", "ao:1")),
                new Case(2, "minimum on and off times", List.of("--object", "ao:1", "--priority", "6")),
                new Case(2, "must be 1 to 16", List.of("--object", "ao:1", "--priority", "17")),
                new Case(5, "has slot 9 in use, with the value 5", List.of("--object", "ao:1", "--priority", "9")),
                new Case(2, "given twice", List.of("--object", "ao:1", "--object", "ao:1", "--priority", "8")),
                new Case(2, "writes no object of this type", List.of("--object", "calendar:1")),
                new Case(2, "give --allow-objects", List.of("--object", "schedule:1")),
                new Case(5, "no present-value", List.of("--object", "av:1")),
                new Case(5, "does not say that it is in service", List.of("--object", "ai:1")),
                new Case(5, "does not give its members", List.of("--object", "channel:1")),
                new Case(2, "--force goes with --file", List.of("--object", "ao:1", "--force")))) {
            List<String> args = new ArrayList<>(List.of("--yes", "probe-write", "6004"));
            args.addAll(c.args());
            CliRun r = site.run(args.toArray(String[]::new));
            assertThat(r.code()).as(c + r.err()).isEqualTo(c.code());
            assertThat(r.err()).contains(c.says());
        }
        // The default of the site does not replace --priority.
        CliRun profile = site.run("--site", "lab", "--yes", "probe-write", "6004", "--object", "ao:1");
        assertThat(profile.code()).as(profile.err()).isEqualTo(2);
        assertThat(profile.err()).contains("give --priority");
        assertThat(site.run("--read-only", "--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8").code())
                .isEqualTo(5);
        assertThat(site.run("probe-write", "6004", "--object", "ao:1", "--priority", "8").code()).isEqualTo(5);
        CliRun dry = site.onTerminal("--dry-run", "probe-write", "6004", "--object", "ao:1", "--priority", "1");
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("dry run, not sent: write 6 to analog-output,1 present-value at priority 1",
                "relinquish analog-output,1 present-value at priority 1");
        assertThat(dry.err()).contains("priority 1 is for life safety");
        assertThat(site.run("--dry-run", "probe-write", "6004", "--object", "ao:1", "--priority", "8").out())
                .contains("\"requests\"");
        assertThat(d.received).doesNotContain("15", "16", "unconfirmed 10");
        assertThat(com.monindo.protocol.bacnet.cli.safety.AgentGate.COMMANDS).doesNotContain("probe-write");
    }

    @Test
    void theVariantsOfDevicesAreReported() throws Exception {
        ScriptedDevice d = scripted(AO, AV);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.put(AO, PropertyIdentifier.MAX_PRES_VALUE, new BACnetValue.Real(4.5f));
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(1f));
        // Object_Identifier accepts a write, and another datatype is converted.
        d.onWrite(w -> {
            if (w.value() instanceof BACnetValue.DoubleValue x && w.priority().isPresent()) {
                d.command(w.object(), (int) w.priority().getAsLong(), new BACnetValue.Real((float) x.value()));
                return ScriptedDevice.IGNORE;
            }
            return w.value() instanceof BACnetValue.DoubleValue ? 37 : ScriptedDevice.APPLY;
        });
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--object", "av:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(check(report, "write-priority").get("outcome")).isEqualTo("pass");
        assertThat(check(report, "write-value-priority").toString()).contains("outcome=variant",
                "refuses a priority here");
        assertThat(check(report, "write-wrong-datatype").toString()).contains("outcome=variant",
                "converts another datatype", "refused, with another error");
        assertThat(check(report, "write-read-only").toString()).contains("outcome=variant", "accepts the write");
        assertThat(check(report, "write-multiple").get("outcome")).isEqualTo("not-applicable");
        assertThat(check(report, "write-multiple-error").get("outcome")).isEqualTo("not-applicable");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);
        assertThat(d.get(AV, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(1f));
        // The maximum is 4.5, so that the value went down.
        assertThat(r.err()).contains("present value 4, the run writes 3");
    }

    @Test
    void aReadOnlyValueIsNotAFailureAndAnIgnoredWriteIs() throws Exception {
        ScriptedDevice d = scripted(AO, AV);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(1f));
        d.onWrite(w -> w.object().equals(AV) ? 40 : ScriptedDevice.IGNORE);
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--object", "av:1", "--priority", "16");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(check(report, "write-value").toString()).contains("not-applicable", "Present_Value is read-only");
        assertThat(check(report, "write-priority").toString()).contains("outcome=fail", "slot 16 does not hold the value");
    }

    @Test
    void theChangeOfAnotherClientIsLeftAndReported() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.onWrite(w -> {
            if (w.priority().isPresent() && !(w.value() instanceof BACnetValue.Null)) {
                d.command(AO, 8, new BACnetValue.Real(77f));
                return ScriptedDevice.IGNORE;
            }
            return refuseIdentifier(w);
        });
        CliRun r = site.onTerminal("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(d.slot(AO, 8)).isEqualTo(new BACnetValue.Real(77f));
        assertThat(d.slot(AO, 16)).isEqualTo(NULL);
        assertThat(r.out()).contains("NOT RESTORED: analog-output,1 present-value, slot 8, empty before the run: it holds "
                + "77, which this run did not write: it was left");
        try (Stream<Path> files = Files.list(dir)) {
            Path f = files.filter(x -> x.getFileName().toString().matches("probe-write-[0-9]{8}-[0-9a-f]{8}\\.json"))
                    .findFirst().orElseThrow();
            Map<String, Object> report = JsonReader.readObject(Files.readString(f));
            assertThat(report.get("notRestored").toString()).contains("slot=8", "written=5");
            assertThat(check(report, "write-no-priority").get("outcome")).isEqualTo("not-applicable");
        }
    }

    @Test
    void aCommandOfAnotherClientBetweenTwoChecksStays() throws Exception {
        ScriptedDevice d = scripted(AO);
        // 5 is also the test value of the run: only the time of the write tells the two clients apart.
        for (float other : new float[] {77f, 5f}) {
            d.commandable(AO, "Valve", new BACnetValue.Real(4f));
            AtomicBoolean once = new AtomicBoolean();
            d.onWrite(w -> {
                if (w.value() instanceof BACnetValue.Null && w.priority().orElse(16) == 16
                        && once.compareAndSet(false, true)) {
                    d.command(AO, 16, NULL);
                    d.command(AO, 8, new BACnetValue.Real(other)); // after the relinquish of the last check
                    return ScriptedDevice.IGNORE;
                }
                return refuseIdentifier(w);
            });
            CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(d.slot(AO, 8)).isEqualTo(new BACnetValue.Real(other));
            assertThat(r.err()).contains("another client changed slot 8");
            Map<String, Object> report = JsonReader.readObject(r.out());
            assertThat(check(report, "write-no-priority").get("outcome")).isEqualTo("pass");
            assertThat(check(report, "write-wrong-datatype").toString()).contains("not-applicable", "another client");
            assertThat(report).containsEntry("notRestored", List.of());
        }
    }

    @Test
    void aNewerValueOfAnotherClientStays() throws Exception {
        ScriptedDevice d = scripted(AV);
        d.put(AV, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Limit"));
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(20f));
        AtomicBoolean once = new AtomicBoolean();
        // The value changes after the plan, before the first write.
        d.onRead(p -> {
            if (p == PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED.value() && once.compareAndSet(false, true)) {
                d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(20.3f));
            }
        });
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "av:1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(once).isTrue();
        assertThat(d.get(AV, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(20.3f));
        assertThat(d.received.stream().filter("15"::equals)).as("Object_Identifier only").hasSize(1);
        // After the write in another datatype, a value close to the present one is not the one of the run.
        d.onRead(p -> { });
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(20f));
        d.onWrite(w -> {
            if (w.value() instanceof BACnetValue.DoubleValue) {
                d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(20.3f));
                return ScriptedDevice.IGNORE;
            }
            return refuseIdentifier(w);
        });
        CliRun close = site.run("--yes", "probe-write", "6004", "--object", "av:1");
        assertThat(close.code()).as(close.err()).isEqualTo(6);
        assertThat(close.err()).contains("which this run did not write: it was left");
        assertThat(d.get(AV, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(20.3f));
    }

    @Test
    void theConfirmationComesAfterEachRequest() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        site.answer(false);
        CliRun r = site.onTerminal("probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isEqualTo(5);
        assertThat(d.received).doesNotContain("15", "16");
        CliRun dry = site.onTerminal("--dry-run", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(dry.out().lines().filter(l -> l.startsWith("dry run, not sent: "))).isNotEmpty()
                .allSatisfy(l -> assertThat(r.err()).contains(l.substring("dry run, not sent: ".length())));
    }

    @Test
    void aWriteWithoutAnAnswerCountsAsSentAndALostNetworkIsReported() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.onWrite(w -> {
            if (w.value() instanceof BACnetValue.Null || w.value() instanceof BACnetValue.ObjectId) {
                return refuseIdentifier(w);
            }
            d.command(AO, 8, w.value()); // applied, but the answer is lost
            return ScriptedDevice.SILENT;
        });
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(check(JsonReader.readObject(r.out()), "write-priority").toString()).contains("outcome=fail",
                "timeout");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);

        d.onWrite(w -> w.value() instanceof BACnetValue.Null ? ScriptedDevice.SILENT : refuseIdentifier(w));
        CliRun lost = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(lost.code()).as(lost.err()).isEqualTo(6);
        assertThat(lost.err()).contains("NOT RESTORED: analog-output,1", "the restore failed");
    }

    @Test
    void ctrlCPutsTheStateBack() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.onWrite(w -> {
            if (w.value() instanceof BACnetValue.Real) {
                d.command(AO, 8, w.value());
                d.put(AO, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(4f)); // slow: the check waits
                return ScriptedDevice.IGNORE;
            }
            return ScriptedDevice.APPLY;
        });
        TestSite.Running run = site.start("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        long end = System.nanoTime() + 20_000_000_000L;
        while (d.slot(AO, 8).equals(NULL) && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertThat(d.slot(AO, 8)).isEqualTo(new BACnetValue.Real(5f));
        run.interrupt();
        CliRun r = run.end();
        assertThat(d.slot(AO, 8)).as(r.err()).isEqualTo(NULL);
        assertThat(d.received.stream().filter("15"::equals)).as("the write and its relinquish").hasSize(2);
        assertThat(r.err()).contains("stopped: putting back the state from before", "report written");
        assertThat(JsonReader.readObject(r.out()).get("settings").toString()).contains("stopped=true");
    }

    @Test
    void anAuditTrailThatFailsStopsTheRunAndTheStateComesBack() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        AtomicBoolean broken = new AtomicBoolean();
        d.onWrite(w -> {
            if (broken.compareAndSet(false, true)) {
                try (Stream<Path> s = Files.walk(site.state())) {
                    Path audit = s.filter(x -> x.getFileName().toString().equals("audit.jsonl")).findFirst().orElseThrow();
                    Files.delete(audit);
                    Files.createDirectory(audit);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return ScriptedDevice.APPLY;
        });
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isEqualTo(1);
        assertThat(r.err()).contains("cannot be written", "Sent before the stop: write 5 to analog-output,1 "
                + "present-value at priority 8", "; relinquish analog-output,1 present-value at priority 8");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);
    }

    private static BACnetValue members(ObjectIdentifier device, ObjectIdentifier... objects) {
        return Datatypes.listOf(DeviceObjectPropertyReference.TYPE).encode(Stream.of(objects).map(o ->
                new DeviceObjectPropertyReference(o, PropertyIdentifier.PRESENT_VALUE, Optional.empty(),
                        Optional.ofNullable(device))).toList());
    }

    private void channel(ScriptedDevice d, ObjectIdentifier o, long group, BACnetValue members) {
        d.put(o, PropertyIdentifier.CHANNEL_NUMBER, new BACnetValue.Unsigned(3));
        d.put(o, PropertyIdentifier.CONTROL_GROUPS, new BACnetValue.ValueList(List.of(new BACnetValue.Unsigned(0),
                new BACnetValue.Unsigned(group))));
        d.put(o, PropertyIdentifier.LIST_OF_OBJECT_PROPERTY_REFERENCES, members);
    }

    @Test
    void aChannelIsCheckedWithEachLayoutUntilOneWorks() throws Exception {
        ScriptedDevice d = scripted(AO, CHANNEL);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        channel(d, CHANNEL, 7, members(null, AO));
        d.onWrite(ProbeWriteCommandTest::refuseIdentifier);
        for (WriteGroupLayout layout : List.of(WriteGroupLayout.STANDARD, WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE)) {
            d.unconfirmed(10, b -> {
                WriteGroupCodec.Decoded g = decode(b);
                if (g.layout() == layout && g.request().groupNumber() == 7 && g.request().changeList().get(0).channel() == 3) {
                    d.command(AO, (int) g.request().writePriority(), ChannelValue.TYPE.encode(
                            g.request().changeList().get(0).value()));
                }
            });
            CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--object", "channel:1",
                    "--priority", "8");
            assertThat(r.code()).as(r.err()).isZero();
            Map<?, ?> group = check(JsonReader.readObject(r.out()), "write-group");
            assertThat(group.get("outcome")).as(group.toString()).isEqualTo(layout == WriteGroupLayout.STANDARD ? "pass"
                    : "variant");
            assertThat(d.slot(AO, 8)).isEqualTo(NULL);
        }
        ObjectIdentifier two = ObjectIdentifier.of(ObjectType.CHANNEL, 2);
        record Case(String says, Runnable change) {
        }
        for (Case c : List.of(
                new Case("name each member with --object", () -> channel(d, CHANNEL, 7, members(null, AO, BO))),
                new Case("has a member in another device", () -> channel(d, CHANNEL, 7, members(
                        ObjectIdentifier.of(ObjectType.DEVICE, 9), AO))),
                new Case("shares its channel number and its control group with channel,2", () -> {
                    channel(d, CHANNEL, 7, members(null, AO));
                    channel(d, two, 7, members(null, BO));
                    ObjectIdentifier dev = ObjectIdentifier.of(ObjectType.DEVICE, 6004);
                    d.put(dev, PropertyIdentifier.OBJECT_LIST, new BACnetValue.ValueList(List.of(
                            new BACnetValue.ObjectId(dev), new BACnetValue.ObjectId(CHANNEL),
                            new BACnetValue.ObjectId(two))));
                }))) {
            c.change().run();
            d.received.clear();
            CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--object", "channel:1",
                    "--priority", "8");
            assertThat(r.code()).as(r.err()).isEqualTo(5);
            assertThat(r.err()).contains(c.says());
            assertThat(d.received).doesNotContain("15", "unconfirmed 10");
        }
    }

    private static WriteGroupCodec.Decoded decode(byte[] b) {
        try {
            return WriteGroupCodec.decode(b, true, DecodeLimits.DEFAULT);
        } catch (DecodeException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aRoundedValueAndAGroupedWriteWithoutEffectAreFound() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4.2f));
        d.put(ObjectIdentifier.of(ObjectType.DEVICE, 6004), PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                new BACnetValue.BitString(services(12, 14, 15, 16)));
        d.answer(16, p -> null);
        d.onWrite(w -> {
            if (w.value() instanceof BACnetValue.Real x) {
                d.command(AO, (int) w.priority().orElse(16), new BACnetValue.Real(Math.round(x.value())));
                return ScriptedDevice.IGNORE;
            }
            return refuseIdentifier(w);
        });
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(check(report, "write-priority").toString()).contains("outcome=variant", "rounds the value");
        assertThat(check(report, "write-multiple").toString()).contains("outcome=fail", "does not hold the value");
        assertThat(check(report, "write-multiple-error").toString()).contains("outcome=variant", "firstInEffect=false",
                "but refused this write alone");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);
        assertThat(d.slot(AO, 16)).isEqualTo(NULL);
    }

    @Test
    void anotherObjectCausesTheErrorWhenObjectIdentifierAcceptsAWrite() throws Exception {
        ScriptedDevice d = scripted(AO, BO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.commandable(BO, "Pump", new BACnetValue.Enumerated(0));
        d.put(ObjectIdentifier.of(ObjectType.DEVICE, 6004), PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                new BACnetValue.BitString(services(12, 14, 15, 16)));
        // The device takes the wrong datatype in a grouped write only: the restore must see it.
        AtomicBoolean second = new AtomicBoolean();
        d.answer(16, p -> {
            d.command(AO, 8, new BACnetValue.Real(5f));
            d.command(BO, 8, second.getAndSet(true) ? new BACnetValue.Unsigned(0) : new BACnetValue.Enumerated(1));
            return null;
        });
        d.onWrite(w -> w.value() instanceof BACnetValue.Unsigned || w.value() instanceof BACnetValue.DoubleValue ? 9
                : ScriptedDevice.APPLY);
        CliRun r = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--object", "bo:1", "--priority", "8");
        assertThat(r.code()).as(r.err()).isZero();
        Map<?, ?> error = check(JsonReader.readObject(r.out()), "write-multiple-error");
        assertThat(error.toString()).contains("outcome=variant", "binary-output,1 present-value",
                "but refused this write alone", "firstInEffect=true");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);
        assertThat(d.slot(BO, 8)).isEqualTo(NULL);
    }

    @Test
    void aRejectOfAGroupedWriteIsAFaultOnlyWhenTheDeviceExecutedTheFirstWrite() throws Exception {
        ScriptedDevice d = scripted(AO);
        d.commandable(AO, "Valve", new BACnetValue.Real(4f));
        d.put(ObjectIdentifier.of(ObjectType.DEVICE, 6004), PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                new BACnetValue.BitString(services(12, 14, 15, 16)));
        d.onWrite(ProbeWriteCommandTest::refuseIdentifier);
        d.answer(16, p -> ScriptedDevice.REJECT);
        CliRun clean = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(clean.code()).as(clean.err()).isZero();
        assertThat(check(JsonReader.readObject(clean.out()), "write-multiple-error").toString()).contains(
                "outcome=variant", "rejects the whole request and executes no write", "firstInEffect=false");

        d.answer(16, p -> {
            d.command(AO, 8, new BACnetValue.Real(5f));
            return ScriptedDevice.REJECT;
        });
        CliRun partial = site.run("--yes", "probe-write", "6004", "--object", "ao:1", "--priority", "8");
        assertThat(partial.code()).as(partial.err()).isZero();
        assertThat(check(JsonReader.readObject(partial.out()), "write-multiple-error").toString()).contains(
                "outcome=fail", "but executed the first write", "firstInEffect=true");
        assertThat(d.slot(AO, 8)).isEqualTo(NULL);
    }

    private static boolean[] services(int... bits) {
        boolean[] b = new boolean[44];
        for (int i : bits) {
            b[i] = true;
        }
        return b;
    }

    @Test
    void testValuesStayInTheLimitsOfTheObject() {
        Optional<BACnetValue> none = Optional.empty();
        ObjectType av = ObjectType.ANALOG_VALUE;
        ObjectType ms = ObjectType.MULTI_STATE_VALUE;
        ObjectType pi = ObjectType.POSITIVE_INTEGER_VALUE;
        ObjectType text = ObjectType.CHARACTERSTRING_VALUE;
        assertThat(WriteTarget.choose(av, new BACnetValue.Real(1f), none, none, none)).contains(new BACnetValue.Real(2f));
        assertThat(WriteTarget.choose(av, new BACnetValue.Real(1f), none, Optional.of(new BACnetValue.Real(1f)), none))
                .contains(new BACnetValue.Real(0f));
        assertThat(WriteTarget.choose(av, new BACnetValue.Real(1f), Optional.of(new BACnetValue.Real(1f)),
                Optional.of(new BACnetValue.Real(1.5f)), none)).isEmpty();
        assertThat(WriteTarget.choose(av, new BACnetValue.Real(Float.NaN), none, none, none)).isEmpty();
        assertThat(WriteTarget.choose(av, new BACnetValue.Real(1e20f), none, none, none)).isEmpty();
        assertThat(WriteTarget.choose(ObjectType.LARGE_ANALOG_VALUE, new BACnetValue.DoubleValue(1), none, none, none))
                .contains(new BACnetValue.DoubleValue(2));
        assertThat(WriteTarget.choose(ms, new BACnetValue.Unsigned(3), none, none, Optional.of(
                new BACnetValue.Unsigned(3)))).contains(new BACnetValue.Unsigned(1));
        assertThat(WriteTarget.choose(ms, new BACnetValue.Unsigned(1), none, none, none)).isEmpty();
        assertThat(WriteTarget.choose(pi, new BACnetValue.Unsigned(0xFFFF_FFFFL), none, none, none))
                .contains(new BACnetValue.Unsigned(0xFFFF_FFFEL));
        assertThat(WriteTarget.choose(ObjectType.INTEGER_VALUE, new BACnetValue.Signed(-1), none, none, none))
                .contains(new BACnetValue.Signed(0));
        assertThat(WriteTarget.choose(text, BACnetValue.CharacterString.of("a"), none, none, none))
                .contains(BACnetValue.CharacterString.of("a*"));
        assertThat(WriteTarget.choose(text, BACnetValue.CharacterString.of("a".repeat(101)), none, none, none))
                .isEmpty();
        assertThat(WriteTarget.otherDatatype(new BACnetValue.Signed(-1))).isEmpty();
        assertThat(WriteTarget.otherDatatype(new BACnetValue.DoubleValue(0.5))).contains(new BACnetValue.Real(0.5f));
        assertThat(WriteTarget.holds(new BACnetValue.Real(5.4f), new BACnetValue.Real(5f))).isTrue();
        assertThat(WriteTarget.holds(new BACnetValue.Real(5.6f), new BACnetValue.Real(5f))).isFalse();
        assertThat(WriteTarget.holds(new BACnetValue.Unsigned(2), new BACnetValue.Unsigned(1))).isFalse();
    }
}
