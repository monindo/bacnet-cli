package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.BACnetServer;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DailySchedule;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet probe}: the checks, the report, and that nothing is changed or sent. */
class ProbeCommandTest {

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

    @Test
    void aGoodDevicePassesAndTheReportHoldsItsNamesAndValues() throws Exception {
        Path file = dir.resolve("probe.json");
        CliRun r = site.run("--read-only", "probe", "6001", "--wait", "1s", "--file", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(report).containsEntry("schema", "bacnet-probe/2").doesNotContainKey("includeValues");
        assertThat((String) report.get("id")).matches("[0-9a-f]{8}");
        Map<?, ?> peer = (Map<?, ?>) report.get("peer");
        assertThat(peer.get("deviceInstance")).isEqualTo(6001L);
        assertThat(peer.get("vendorId")).isEqualTo(999L);
        assertThat(peer.get("vendorName")).isEqualTo("Example vendor");
        assertThat(peer.get("address")).isEqualTo("link:01");
        List<?> checks = (List<?>) report.get("checks");
        assertThat(checks).extracting(c -> (Object) ((Map<?, ?>) c).get("check")).containsExactly("discovery",
                "device-identity", "capabilities", "who-has", "routers", "wildcard-instance", "object-list",
                "array-bounds", "unknown-object", "unknown-property", "large-property-identifiers",
                "read-property-multiple", "read-batch", "all-properties", "property-list", "object-properties",
                "segmentation", "cov", "cov-multiple", "monitor", "events", "trend-logs", "files", "schedules",
                "audit-logs", "bbmd-tables", "time");
        for (Object c : checks) {
            assertThat(((Map<?, ?>) c).get("outcome")).as(c.toString()).isIn("pass", "not-applicable");
        }
        for (String pass : List.of("discovery", "who-has", "wildcard-instance", "object-list", "read-batch",
                "all-properties", "property-list", "object-properties", "segmentation", "cov", "monitor", "time")) {
            assertThat(check(report, pass).get("outcome")).as(pass + " " + check(report, pass)).isEqualTo("pass");
        }
        assertThat(check(report, "cov").get("facts").toString()).contains("object-unconfirmed=works",
                "object-confirmed=works");
        assertThat(check(report, "monitor").get("facts").toString()).contains("default=value", "poll-only=value");
        assertThat(check(report, "trend-logs").get("outcome")).isEqualTo("not-applicable");
        assertThat(report.get("points").toString()).contains("object=analog-input,1", "Supply temperature", "21.5");
        assertThat(Files.readString(file)).isEqualTo(r.out());
        assertThat(report.get("anomalies")).isEqualTo(List.of());
        assertThat(r.err()).contains("report written: " + file, "It holds the address, the object names and the "
                + "values of the device.", "send it to dev@monindo.com, also when every check passes",
                "The command did not send the report.");
        CliRun again = site.run("probe", "6001", "--wait", "1s", "--file", file.toString());
        assertThat(again.code()).isEqualTo(2);
        assertThat(again.err()).contains("exists: give --force");
    }

    @Test
    void theReportAlwaysGoesToAFileAndNoCovMakesNoSubscription() throws Exception {
        ScriptedDevice d = site.addScripted(6004, (byte) 4);
        services(d, 5, 12, 14, 38);
        point(d);
        CliRun r = site.onTerminal("probe", "6004", "--wait", "1s", "--no-cov");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("CHECK", "large-property-identifiers", "pass", "--no-cov");
        assertThat(d.received).doesNotContain("5", "28");
        try (Stream<Path> files = Files.list(dir)) {
            List<String> names = files.map(f -> f.getFileName().toString()).filter(n -> n.startsWith("probe-"))
                    .toList();
            assertThat(names).hasSize(1).first().asString().matches("probe-[0-9]{8}-[0-9a-f]{8}\\.json");
        }
    }

    /** The bits of Protocol_Services_Supported. */
    private static void services(ScriptedDevice d, int... bits) {
        boolean[] b = new boolean[44];
        for (int i : bits) {
            b[i] = true;
        }
        d.put(ObjectIdentifier.of(ObjectType.DEVICE, d.instance()), PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED,
                new BACnetValue.BitString(b));
    }

    private static final ObjectIdentifier AV = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    private static void point(ScriptedDevice d, ObjectIdentifier... more) {
        d.put(AV, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Level"));
        d.put(AV, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(4f));
        List<BACnetValue> list = new ArrayList<>();
        list.add(new BACnetValue.ObjectId(ObjectIdentifier.of(ObjectType.DEVICE, d.instance())));
        list.add(new BACnetValue.ObjectId(AV));
        for (ObjectIdentifier o : more) {
            list.add(new BACnetValue.ObjectId(o));
        }
        d.put(ObjectIdentifier.of(ObjectType.DEVICE, d.instance()), PropertyIdentifier.OBJECT_LIST,
                new BACnetValue.ValueList(list));
    }

    @Test
    void aDeviceWithoutAFirstNotificationIsAVariantAndTheSubscriptionIsCancelled() throws Exception {
        ScriptedDevice d = site.addScripted(6004, (byte) 4);
        services(d, 5, 12, 14);
        point(d);
        d.answer(5, p -> null);
        CliRun r = site.run("probe", "6004", "--wait", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        Map<?, ?> cov = check(JsonReader.readObject(r.out()), "cov");
        assertThat(cov.get("outcome")).isEqualTo("variant");
        assertThat(cov.get("findings").toString()).contains("no first notification");
        // Two forms and the monitor, each with its cancel.
        assertThat(d.received.stream().filter("5"::equals).count()).isGreaterThanOrEqualTo(6);
        // A cancel is a request without the lifetime and the kind of notification: only two parameters.
        assertThat(d.parameters(5).length).isLessThan(12);
        assertThat(d.received).doesNotContain("15", "16");
    }

    @Test
    void ctrlCCancelsTheSubscription() throws Exception {
        ScriptedDevice d = site.addScripted(6004, (byte) 4);
        services(d, 5, 12, 14);
        point(d);
        d.answer(5, p -> null);
        TestSite.Running run = site.start("probe", "6004", "--wait", "1s");
        long end = System.nanoTime() + 20_000_000_000L;
        while (!d.received.contains("5") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertThat(d.received).contains("5");
        Thread.sleep(200); // the client has the answer to its subscription
        int subscription = d.parameters(5).length;
        run.interrupt();
        run.end();
        assertThat(d.received.stream().filter("5"::equals).count()).isEqualTo(2);
        assertThat(d.parameters(5).length).as("the cancel has no lifetime").isLessThan(subscription);
        assertThat(d.received).doesNotContain("15", "16");
    }

    @Test
    void theOptionalObjectsAreChecked() throws Exception {
        ObjectIdentifier audit = ObjectIdentifier.of(ObjectType.AUDIT_LOG, 1);
        BACnetValue.Date any = new BACnetValue.Date(-1, -1, -1, -1);
        BACnetServer server = site.addDevice(6005, (byte) 5, "Rich", b -> b
                .alarmAcknowledgementPolicy(AlarmAcknowledgementPolicy.allowAll()),
                LocalObject.file(1, "Config").content(new byte[100]).build(),
                LocalObject.calendar(1, "Holidays").dateList(List.of(new CalendarEntry.OfDate(any))).build(),
                LocalObject.schedule(1, "Hours").scheduleDefault(new BACnetValue.Real(1))
                        .weeklySchedule(Collections.nCopies(7, new DailySchedule(List.of()))).build(),
                LocalObject.analogValue(1, "Level").writable().build(),
                LocalObject.trendLog(1, "Changes").bufferSize(20).logDeviceObjectProperty(AV,
                        PropertyIdentifier.PRESENT_VALUE).logInterval(Duration.ofSeconds(1)).build());
        assertThat(server).isNotNull();
        Thread.sleep(2500);
        CliRun r = site.run("probe", "6005", "--wait", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        for (String pass : List.of("files", "schedules", "trend-logs")) {
            assertThat(check(report, pass).get("outcome")).as(pass + " " + check(report, pass)).isEqualTo("pass");
        }
        assertThat(check(report, "trend-logs").get("requests")).as(check(report, "trend-logs").toString())
                .isEqualTo(3L);
        assertThat(check(report, "schedules").get("facts").toString()).contains("schedules=1", "calendars=1");

        ScriptedDevice d = site.addScripted(6004, (byte) 4);
        services(d, 3, 4, 5, 6, 12, 14, 35, 38, 39, 41);
        ObjectIdentifier schedule = ObjectIdentifier.of(ObjectType.SCHEDULE, 1);
        d.put(schedule, PropertyIdentifier.WEEKLY_SCHEDULE, new BACnetValue.Real(1f));
        d.file(1, "abc".getBytes(StandardCharsets.US_ASCII));
        point(d, schedule, audit, ObjectIdentifier.of(ObjectType.TREND_LOG, 1), ObjectIdentifier.of(ObjectType.FILE,
                9));
        CliRun bad = site.run("probe", "6004", "--wait", "1s");
        Map<String, Object> second = JsonReader.readObject(bad.out());
        assertThat(check(second, "audit-logs").get("outcome")).isEqualTo("not-applicable");
        assertThat(check(second, "schedules").get("findings").toString()).contains("does not decode", "weekly-schedule");
        for (String fail : List.of("schedules", "trend-logs", "events", "cov", "cov-multiple", "files")) {
            assertThat(check(second, fail).get("outcome")).as(fail + " " + check(second, fail)).isEqualTo("fail");
        }
    }

    @Test
    void eachOperationOfTheClientIsCoveredOrLeftOutOnPurpose() throws Exception {
        Set<String> tables = new TreeSet<>();
        List<Map<String, String>> all = List.of(ProbeCoverage.READ, ProbeCoverage.CHANGE, ProbeCoverage.EXCLUDED,
                ProbeCoverage.LOCAL);
        all.forEach(m -> tables.addAll(m.keySet()));
        assertThat(all.stream().mapToInt(Map::size).sum()).as("each operation is in one table").isEqualTo(tables.size());
        Set<String> client = new TreeSet<>();
        for (Method m : BACnetClient.class.getMethods()) {
            if (!m.isSynthetic() && !m.getDeclaringClass().equals(Object.class)) {
                client.add(m.getName());
            }
        }
        assertThat(tables).isEqualTo(client);
        CliRun r = site.run("probe", "6001", "--wait", "1s");
        List<?> checks = (List<?>) JsonReader.readObject(r.out()).get("checks");
        assertThat(checks.stream().map(c -> ((Map<?, ?>) c).get("check").toString()))
                .containsAll(ProbeCoverage.READ.values());
        assertThat(checks).hasSizeLessThanOrEqualTo(ProbeReport.MAX_CHECKS);
    }

    @Test
    void theTablesOfABbmdAreReadOverUdp() throws Exception {
        Path ede = dir.resolve("ede");
        assertThat(site.run("ede", "export", "6001", "--dir", ede.toString(), "--prefix", "Plant").code()).isZero();
        int port = TestPorts.udp();
        try (TestSite udp = TestSite.empty(dir.resolve("udp")).realNetwork().directory(dir)) {
            TestSite.Running sim = udp.start("--bind", "127.0.0.1", "--port", String.valueOf(port), "--broadcast",
                    "127.0.0.1", "sim", "--ede", ede.toString(), "--prefix", "Plant", "--device", "6001",
                    "--duration", "60s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun r = udp.run("--bind", "127.0.0.1", "--port", String.valueOf(TestPorts.udp()), "--broadcast",
                    "127.0.0.1", "probe", "127.0.0.1:" + port, "--wait", "1s", "--no-cov");
            assertThat(r.code()).as(r.err()).isZero();
            Map<String, Object> report = JsonReader.readObject(r.out());
            assertThat(((Map<?, ?>) report.get("peer")).get("address")).isEqualTo("127.0.0.1:" + port);
            assertThat(check(report, "bbmd-tables").get("outcome")).as(check(report, "bbmd-tables").toString())
                    .isEqualTo("not-applicable");
            sim.interrupt();
        }
    }

    @Test
    void textOfTheDeviceIsPrintableAndCut() {
        assertThat(ProbeReport.text("a\u200eb\n", 200)).isEqualTo("a\\u200eb");
        assertThat(ProbeReport.text("x".repeat(500), 200)).hasSize(200);
        assertThat(ProbeReport.security(List.of(new Json.Raw("{\"security\": true}")))).isTrue();
        assertThat(ProbeReport.security(List.of(new Json.Raw("{\"security\":false}")))).isFalse();
    }

    @Test
    void aBrokenDeviceFailsAndItsAnomalyReportIsInTheProbeReport() throws Exception {
        ScriptedDevice bad = site.addScripted(6003, (byte) 3);
        bad.malformed(PropertyIdentifier.of(4096));
        CliRun r = site.run("probe", "6003", "--wait", "1s");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        Map<?, ?> large = check(report, "large-property-identifiers");
        assertThat(large.get("outcome")).isEqualTo("fail");
        assertThat(large.get("findings")).asString().contains("device,6003 property 4096", "protocol-error");
        assertThat(check(report, "unknown-object").get("outcome")).isEqualTo("fail");
        assertThat(check(report, "object-list").get("outcome")).isEqualTo("fail");
        assertThat(check(report, "read-property-multiple").get("outcome")).isNotEqualTo("not-applicable");
        assertThat(check(report, "time").get("outcome")).isEqualTo("pass");
        List<?> anomalies = (List<?>) report.get("anomalies");
        assertThat(anomalies).hasSize(1);
        Map<?, ?> anomaly = (Map<?, ?>) anomalies.get(0);
        assertThat(anomaly.get("schema")).isEqualTo("bacnet-anomaly/1");
        assertThat(large.get("findings")).asString().contains("report=" + anomaly.get("id"));
        assertThat(r.err()).doesNotContain("BACnet anomaly report");
    }

    @Test
    void aSilentDeviceIsNoAnswerAndTheOptionsAreChecked() {
        CliRun r = site.run("probe", "6099", "--wait", "1s");
        assertThat(r.code()).isEqualTo(3);
        assertThat(r.err()).contains("device 6099 does not answer");
        assertThat(site.run("probe", "6001", "--max-objects", "0").code()).isEqualTo(2);
        assertThat(site.run("probe", "6001", "--wait", "0s").code()).isEqualTo(2);
        assertThat(site.run("probe", "6001", "--force").code()).isEqualTo(2);
    }

    @Test
    void eachFailureHasItsNormalisedKind() {
        assertThat(ProbeReport.outcome(new BACnetTimeoutException("t", 3))).containsEntry("kind", "timeout");
        assertThat(ProbeReport.outcome(new BACnetRejectException(RejectReason.UNRECOGNIZED_SERVICE)))
                .containsEntry("kind", "reject").containsEntry("reason", "unrecognized-service");
        assertThat(ProbeReport.outcome(new BACnetAbortException(AbortReason.SEGMENTATION_NOT_SUPPORTED, true)))
                .containsEntry("kind", "abort").containsEntry("fromServer", true);
        assertThat(ProbeReport.outcome(new BACnetProtocolException("bad (report 0a1b2c3d)")))
                .containsEntry("kind", "protocol-error").containsEntry("report", "0a1b2c3d");
        assertThat(ProbeReport.outcome(new BACnetDeviceNotFoundException(new com.monindo.protocol.bacnet.DeviceIdentifier(9)))).containsEntry("kind",
                "device-not-found");
        assertThat(ProbeReport.outcome(new BACnetOverloadException("x"))).containsEntry("kind", "overload");
        assertThat(ProbeReport.outcome(new BACnetTransportException("x", new java.io.IOException("y")))).containsEntry("kind",
                "transport-error");
    }
}
