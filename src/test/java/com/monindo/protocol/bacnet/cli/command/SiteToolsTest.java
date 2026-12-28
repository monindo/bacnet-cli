package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.snapshot.Snapshot;
import com.monindo.protocol.bacnet.cli.snapshot.SnapshotDiff;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Snapshot, diff, sim --from, the audits, survey, ede diff and epics. */
class SiteToolsTest {

    private static final ObjectIdentifier AO1 = new ObjectIdentifier(ObjectType.ANALOG_OUTPUT, 1);

    @TempDir
    Path dir;

    private TestSite site;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir.resolve("site"));
    }

    @AfterEach
    void stop() {
        site.close();
    }

    @Test
    void aSnapshotReadsBackAndDiffShowsAChange() throws Exception {
        Path a = dir.resolve("a.json");
        CliRun r = site.run("snapshot", "6001", "--file", a.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.err()).contains("1 devices, 5 objects");
        Snapshot s = Snapshot.parse(Files.readString(a), "a.json");
        assertThat(s.devices()).singleElement().satisfies(d -> {
            assertThat(d.instance()).isEqualTo(6001);
            assertThat(d.object(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1)).orElseThrow()
                    .value(PropertyIdentifier.PRESENT_VALUE)).contains(new BACnetValue.Real(21.5f));
        });
        assertThat(site.run("snapshot", "6001", "--file", a.toString()).code()).isEqualTo(2);
        CliRun same = site.onTerminal("diff", a.toString(), "--live");
        assertThat(same.code()).as(same.err()).isZero();
        assertThat(same.out()).isEqualTo("no difference\n");
        assertThat(site.run("--yes", "write", "6001", "analog-output,1", "42", "--priority", "8").code()).isZero();
        CliRun live = site.onTerminal("diff", a.toString(), "--live");
        assertThat(live.out()).contains("device 6001 analog-output,1 present-value: 0 -> 42",
                "device 6001 analog-output,1 priority-array");
        Path b = dir.resolve("b.json");
        assertThat(site.run("snapshot", "6001", "--file", b.toString()).code()).isZero();
        CliRun files = site.run("diff", a.toString(), b.toString(), "--ignore", "present-value", "--ignore", "pv");
        Map<String, Object> doc = JsonReader.readObject(files.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/diff/1").containsEntry("equal", false);
        assertThat(files.out()).contains("priority-array").doesNotContain("\"property\": \"present-value\"");
        assertThat(site.run("diff", a.toString()).code()).isEqualTo(2);
        assertThat(site.run("diff", a.toString(), b.toString(), "--live").code()).isEqualTo(2);
        CliRun stdout = site.run("snapshot", "6001");
        assertThat(JsonReader.readObject(stdout.out())).containsEntry("schema", "bacnet-snapshot/1");
    }

    @Test
    void theDiffOfSnapshotsFindsDevicesAndObjectsAddedAndRemoved() {
        ObjectIdentifier ai = new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1);
        ObjectIdentifier bi = new ObjectIdentifier(ObjectType.BINARY_INPUT, 1);
        Snapshot.Item one = new Snapshot.Item(ai, "all", Map.of("present-value", new BACnetValue.Real(1f),
                "local-time", new BACnetValue.Time(1, 2, 3, 4)), Map.of());
        Snapshot.Item two = new Snapshot.Item(ai, "all", Map.of("present-value", new BACnetValue.Real(2f),
                "local-time", new BACnetValue.Time(5, 6, 7, 8)), Map.of());
        Snapshot.Item extra = new Snapshot.Item(bi, "all", Map.of(), Map.of());
        Snapshot a = new Snapshot("t1", Optional.empty(), List.of(
                new Snapshot.Device(1, Optional.empty(), List.of(one, extra), false, Optional.empty()),
                new Snapshot.Device(2, Optional.empty(), List.of(), false, Optional.empty())));
        Snapshot b = new Snapshot("t2", Optional.empty(), List.of(
                new Snapshot.Device(1, Optional.empty(), List.of(two), false, Optional.empty()),
                new Snapshot.Device(3, Optional.empty(), List.of(), false, Optional.empty())));
        List<SnapshotDiff.Device> diff = SnapshotDiff.compare(a, b, Set.of());
        assertThat(diff).extracting(d -> d.instance() + " " + d.status()).containsExactly("1 changed", "2 removed",
                "3 added");
        assertThat(diff.get(0).objects()).extracting(o -> o.id() + " " + o.status()).hasSize(2);
        assertThat(diff.get(0).objects().get(0).properties()).singleElement()
                .satisfies(p -> assertThat(p.property()).isEqualTo("present-value"));
        assertThat(SnapshotDiff.compare(b, a, Set.of("present-value")).get(0).objects()).singleElement()
                .satisfies(o -> assertThat(o.status()).isEqualTo(SnapshotDiff.Status.ADDED));
        Snapshot back = Snapshot.parse(a.toJson(), "a");
        assertThat(back).isEqualTo(a);
    }

    @Test
    void aSnapshotThatIsNotValidIsRefused() throws Exception {
        Path f = dir.resolve("bad.json");
        for (String text : List.of("not json", "{\"schema\":\"other\"}",
                "{\"schema\":\"bacnet-snapshot/1\",\"taken\":\"t\",\"devices\":[{\"device\":-1,\"objects\":[]}]}",
                "{\"schema\":\"bacnet-snapshot/1\",\"taken\":\"t\",\"devices\":[{\"device\":1,\"objects\":"
                        + "[{\"object\":\"nothing\",\"properties\":{}}]}]}",
                "{\"schema\":\"bacnet-snapshot/1\",\"taken\":\"t\",\"devices\":[{\"device\":1,\"objects\":"
                        + "[{\"object\":\"analog-input,1\",\"properties\":{\"x\":{\"type\":\"unknown\"}}}]}]}",
                "{\"schema\":\"bacnet-snapshot/1\",\"taken\":1,\"devices\":[]}",
                "{\"schema\":\"bacnet-snapshot/1\",\"taken\":\"t\",\"devices\":{}}")) {
            Files.writeString(f, text);
            assertThat(site.run("diff", f.toString(), f.toString()).code()).as(text).isEqualTo(2);
        }
        CliRun missing = site.run("diff", dir.resolve("missing.json").toString(), f.toString());
        assertThat(missing.code()).isEqualTo(2);
        assertThat(missing.err()).contains("missing.json cannot be read: the file does not exist");
    }

    @Test
    void simFromASnapshotClonesTheDevice() throws Exception {
        Path snap = dir.resolve("snap.json");
        assertThat(site.run("--yes", "write", "6001", "multi-state-value,1", "2", "--priority", "10").code())
                .isZero();
        assertThat(site.run("snapshot", "6001", "--file", snap.toString()).code()).isZero();
        Path trend = dir.resolve("trend.csv");
        Files.writeString(trend, "time,kind,value,flags\n2026-12-21T08:00:00,value,30.5,\n"
                + "2026-12-21T08:01:00,value,31.5,\n2026-12-21T08:02:00,log-status,x,\n");
        try (TestSite clone = TestSite.empty(dir.resolve("clone"))) {
            TestSite.Running sim = clone.start("sim", "--from", snap.toString(), "--device", "6001",
                    "--generator", "replay:" + trend, "--period", "1s", "--duration", "5s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun r = clone.run("read", "6001", "analog-input,1", "object-name", "units");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.out()).contains("Supply temperature");
            CliRun states = clone.run("read", "6001", "multi-state-value,1", "state-text");
            assertThat(states.out()).contains("Manual");
            Thread.sleep(1500);
            CliRun pv = clone.run("read", "6001", "analog-input,1", "present-value");
            assertThat(pv.out()).containsAnyOf("30.5", "31.5");
            CliRun model = clone.run("read", "6001", "device,6001", "model-name");
            assertThat(model.out()).contains("Snapshot simulator");
            CliRun end = sim.end();
            assertThat(end.code()).as(end.err()).isZero();
            assertThat(end.out()).contains("mode: device 6001", "generator: replay of 2 values on 1 analog inputs");
        }
        try (TestSite clone = TestSite.empty(dir.resolve("gateway"))) {
            TestSite.Running sim = clone.start("sim", "--from", snap.toString(), "--gateway", "7000", "--network",
                    "5", "--virtual-network", "6", "--duration", "4s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun gateway = clone.run("read", "7000", "device,7000", "object-name", "model-name");
            assertThat(gateway.code()).as(gateway.err()).isZero();
            assertThat(gateway.out()).as("the gateway of a snapshot is not an EDE gateway")
                    .contains("Snapshot gateway", "Snapshot simulator").doesNotContain("EDE");
            assertThat(sim.end().code()).isZero();
        }
    }

    @Test
    void simFromASnapshotChecksItsOptions() throws Exception {
        Path snap = dir.resolve("snap.json");
        assertThat(site.run("snapshot", "6001", "--file", snap.toString()).code()).isZero();
        String s = snap.toString();
        assertThat(site.run("sim", "--from", s, "--device", "9").code()).isEqualTo(2);
        assertThat(site.run("sim", "--from", s, "--ede", s, "--device", "6001").code()).isEqualTo(2);
        assertThat(site.run("sim", "--from", s, "--prefix", "x", "--device", "6001").code()).isEqualTo(2);
        assertThat(site.run("sim", "--from", s, "--device", "6001", "--max-objects", "3").code()).isEqualTo(2);
        assertThat(site.run("sim", "--from", s, "--gateway", "6001", "--network", "5", "--virtual-network", "6")
                .code()).isEqualTo(2);
        assertThat(site.run("sim", "--from", s, "--device", "6001", "--generator", "zigzag").code()).isEqualTo(2);
        Path empty = dir.resolve("empty.csv");
        Files.writeString(empty, "time,kind,value,flags\n");
        assertThat(site.run("sim", "--from", s, "--device", "6001", "--generator", "replay:" + empty).err())
                .contains("no numeric value");
        Files.writeString(empty, "a,b\n");
        assertThat(site.run("sim", "--from", s, "--device", "6001", "--generator", "replay:" + empty).code())
                .isEqualTo(2);
        assertThat(site.run("sim", "--ede", s, "--device", "6001").code()).isEqualTo(2);
    }

    @Test
    void auditOverridesFlagsTheManualOperatorAndOutOfService() throws Exception {
        assertThat(site.run("--yes", "write", "6001", "analog-output,1", "42", "--priority", "8").code()).isZero();
        assertThat(site.run("--yes", "write", "6001", "multi-state-value,1", "2", "--priority", "12").code())
                .isZero();
        assertThat(site.run("--yes", "write", "6001", "analog-input,1", "true", "--property", "out-of-service")
                .code()).isZero();
        CliRun r = site.run("audit", "overrides", "6001");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/audit-overrides/1").containsEntry("flagged", 2L);
        List<?> findings = (List<?>) doc.get("findings");
        assertThat(findings).extracting(f -> ((Map<?, ?>) f).get("object") + " " + ((Map<?, ?>) f).get("kind") + " "
                + ((Map<?, ?>) f).get("flagged")).contains("analog-output,1 priority true",
                "multi-state-value,1 priority false", "analog-input,1 out-of-service true");
        CliRun table = site.onTerminal("audit", "overrides", "6001", "--priorities", "12");
        assertThat(table.out()).contains("priority 12 = 2", "out-of-service");
        assertThat(site.run("audit", "overrides", "6001", "--priorities", "17").code()).isEqualTo(2);
        assertThat(site.run("audit", "overrides").code()).isEqualTo(2);
        assertThat(site.run("audit", "overrides", "--all", "--wait", "1s").code()).isZero();
    }

    @Test
    void auditHealthMeasuresEachDeviceAndFindsSilentOnes() throws Exception {
        ScriptedDevice gone = site.addScripted(6003, (byte) 3);
        assertThat(site.run("discover", "--wait", "1s").code()).isZero();
        site.addDevice(6002, (byte) 2, "Annex");
        CliRun r = site.run("audit", "health", "6001", "6002");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/audit-health/1");
        assertThat((List<?>) doc.get("devices")).hasSize(2).allSatisfy(d -> assertThat(((Map<?, ?>) d)
                .get("responseMs")).isNotNull());
        CliRun all = site.onTerminal("audit", "health", "--all", "--wait", "1s");
        assertThat(all.code()).as(all.err()).isZero();
        assertThat(all.out()).contains("RESPONSE");
        assertThat(site.run("audit", "health", "6001", "--slow", "1ms").code()).isEqualTo(2);
        assertThat(site.run("audit", "health", "6001", "--drift", "2d").code()).isEqualTo(2);
        gone.close();
        CliRun silent = site.run("audit", "health", "--all", "--wait", "1s");
        assertThat(silent.out()).contains("\"silent\"", "\"device\": 6003");
        assertThat(site.run("audit", "health", "6003").code()).isEqualTo(3);
    }

    @Test
    void surveyWritesItsReports() throws Exception {
        site.addDevice(6002, (byte) 2, "Annex <b>&</b>");
        CliRun r = site.run("survey", "--deep", "--wait", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/survey/1").containsEntry("deep", true);
        assertThat((List<?>) doc.get("devices")).hasSize(2);
        assertThat(r.out()).contains("\"analog-input\": 1");
        Path html = dir.resolve("site.html");
        CliRun h = site.onTerminal("survey", "--wait", "1s", "--report", html.toString());
        assertThat(h.code()).as(h.err()).isZero();
        assertThat(h.out()).contains("DEVICE", "6002");
        assertThat(Files.readString(html)).contains("<header><strong>Monindo</strong> bacnet</header>", "<footer>Monindo bacnet ",
                "<h1>Site survey</h1>", "Annex &lt;b&gt;&amp;&lt;/b&gt;")
                .doesNotContain("<b>&</b>", "<script");
        Path md = dir.resolve("site.md");
        assertThat(site.run("survey", "--wait", "1s", "--report", md.toString()).code()).isZero();
        assertThat(Files.readString(md)).contains("# Site survey", "Annex \\<b\\>\\&\\</b\\>");
        assertThat(site.run("--output", "md", "survey", "--wait", "1s").out()).contains("## Devices");
        assertThat(site.run("survey", "--report", dir.resolve("x.txt").toString()).code()).isEqualTo(2);
        assertThat(site.run("survey", "--force").code()).isEqualTo(2);
        Path json = dir.resolve("site.json");
        assertThat(site.run("survey", "--wait", "1s", "--report", json.toString()).code()).isZero();
        assertThat(JsonReader.readObject(Files.readString(json))).containsEntry("schema", "bacnet-cli/survey/1");
    }

    @Test
    void edeDiffFindsPointsAddedRemovedAndChanged() throws Exception {
        Path a = dir.resolve("a");
        Path b = dir.resolve("b");
        assertThat(site.run("ede", "export", "6001", "--dir", a.toString(), "--prefix", "Plant").code()).isZero();
        site.addDevice(6002, (byte) 2, "Annex");
        assertThat(site.run("ede", "export", "6001", "6002", "--dir", b.toString(), "--prefix", "Plant").code())
                .isZero();
        Path file = b.resolve("Plant_EDE.csv");
        Files.writeString(file, Files.readString(file).replace("Supply temperature", "Supply air"));
        CliRun r = site.run("ede", "diff", a.resolve("Plant").toString(), file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/ede-diff/1").containsEntry("equal", false);
        assertThat(r.out()).contains("\"added\"", "Supply air");
        CliRun table = site.onTerminal("ede", "diff", file.toString(), a.resolve("Plant").toString());
        assertThat(table.out()).contains("removed", "object-name: Supply air -> Supply temperature");
        CliRun same = site.onTerminal("ede", "diff", a.resolve("Plant").toString(), a.resolve("Plant").toString());
        assertThat(same.out()).startsWith("no difference");
        assertThat(site.run("ede", "diff", dir.resolve("none/Plant").toString(), file.toString()).code())
                .isEqualTo(2);
    }

    @Test
    void epicsDescribesTheDevice() throws Exception {
        CliRun r = site.run("epics", "6001");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).startsWith("PICS 0\n").contains("Vendor Name: \"Example vendor\"",
                "BACnet Standard Application Services Supported:", " ReadProperty Execute",
                "Standard Object-Types Supported:", " AnalogInput", "object-name: \"Supply temperature\"",
                "ISO 10646 (UTF-8)", "Maximum APDU size in octets", "It is not a conformance statement")
                .endsWith("End of BACnet Protocol Implementation Conformance Statement\n");
        Path f = dir.resolve("device.epics");
        assertThat(site.run("epics", "6001", "--file", f.toString()).code()).isZero();
        String time = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:]{8}Z|local-(date|time): .*"; // the clock moves between the runs
        assertThat(r.out()).containsPattern(time);
        assertThat(Files.readString(f).replaceAll(time, "TIME")).isEqualTo(r.out().replaceAll(time, "TIME"));
        assertThat(site.run("epics", "6001", "--force").code()).isEqualTo(2);
        assertThat(EpicsCommand.title("read-property-multiple")).isEqualTo("ReadPropertyMultiple");
        assertThat(EpicsCommand.value(ObjectType.ANALOG_INPUT, PropertyIdentifier.STATUS_FLAGS,
                new BACnetValue.BitString(true, false))).isEqualTo("(T,F)");
        assertThat(EpicsCommand.value(ObjectType.ANALOG_INPUT, PropertyIdentifier.OUT_OF_SERVICE,
                new BACnetValue.Bool(false))).isEqualTo("FALSE");
        assertThat(EpicsCommand.value(ObjectType.ANALOG_INPUT, PropertyIdentifier.PRIORITY_ARRAY,
                new BACnetValue.ValueList(List.of(new BACnetValue.Null())))).isEqualTo("{NULL}");
        assertThat(((BACnetValue.Real) site.server().presentValue(AO1)).value()).isZero();
    }
}
