package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet probe}: the checks, the report, and what the report keeps out. */
class ProbeCommandTest {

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

    private static Map<?, ?> check(Map<String, Object> report, String name) {
        return ((List<?>) report.get("checks")).stream().map(c -> (Map<?, ?>) c)
                .filter(c -> c.get("check").equals(name)).findFirst().orElseThrow();
    }

    @Test
    void aGoodDevicePassesAndTheReportHoldsNoNameOrValue() throws Exception {
        Path file = dir.resolve("probe.json");
        CliRun r = site.run("probe", "6001", "--wait", "1s", "--file", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> report = JsonReader.readObject(r.out());
        assertThat(report).containsEntry("schema", "bacnet-probe/1").containsEntry("includeValues", false);
        assertThat((String) report.get("id")).matches("[0-9a-f]{8}");
        Map<?, ?> peer = (Map<?, ?>) report.get("peer");
        assertThat(peer.get("deviceInstance")).isEqualTo(6001L);
        assertThat(peer.get("vendorId")).isEqualTo(999L);
        assertThat(peer.get("vendorName")).isEqualTo("Example vendor");
        assertThat(peer.containsKey("address")).isFalse();
        List<?> checks = (List<?>) report.get("checks");
        assertThat(checks).extracting(c -> (Object) ((Map<?, ?>) c).get("check")).containsExactly("discovery",
                "device-identity", "capabilities", "wildcard-instance", "object-list", "array-bounds",
                "unknown-object", "unknown-property", "large-property-identifiers", "read-property-multiple",
                "property-list", "object-properties", "segmentation", "events", "trend-logs", "time");
        for (String pass : List.of("discovery", "capabilities", "wildcard-instance", "object-list", "array-bounds",
                "unknown-object", "unknown-property", "large-property-identifiers", "read-property-multiple",
                "property-list", "object-properties", "segmentation")) {
            assertThat(check(report, pass).get("outcome")).as(pass + " " + check(report, pass)).isEqualTo("pass");
        }
        assertThat(check(report, "trend-logs").get("outcome")).isEqualTo("not-applicable");
        assertThat(check(report, "time").get("reason")).isEqualTo("the device gives no Local_Date and Local_Time");
        assertThat(r.out()).doesNotContain("Supply temperature", "21.5", "link:");
        assertThat(Files.readString(file)).isEqualTo(r.out());
        assertThat(report.get("anomalies")).isEqualTo(List.of());
        assertThat(r.err()).contains("report " + report.get("id") + ": read it, then attach it");
        CliRun table = site.onTerminal("probe", "6001", "--wait", "1s");
        assertThat(table.out()).contains("CHECK", "large-property-identifiers", "pass");
        CliRun values = site.run("probe", "6001", "--wait", "1s", "--include-values");
        assertThat(JsonReader.readObject(values.out()).get("peer")).asString().contains("address=link:01");
    }

    @Test
    void aBrokenDeviceFailsAndItsAnomalyReportIsInTheProbeReport() throws Exception {
        ScriptedDevice bad = site.addScripted(6003, (byte) 3);
        bad.malformed(PropertyIdentifier.of(4096));
        CliRun r = site.run("probe", "6003", "--wait", "1s", "--include-values");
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
        assertThat(ProbeCommand.outcome(new BACnetTimeoutException("t", 3))).containsEntry("kind", "timeout");
        assertThat(ProbeCommand.outcome(new BACnetRejectException(RejectReason.UNRECOGNIZED_SERVICE)))
                .containsEntry("kind", "reject").containsEntry("reason", "unrecognized-service");
        assertThat(ProbeCommand.outcome(new BACnetAbortException(AbortReason.SEGMENTATION_NOT_SUPPORTED, true)))
                .containsEntry("kind", "abort").containsEntry("fromServer", true);
        assertThat(ProbeCommand.outcome(new BACnetProtocolException("bad (report 0a1b2c3d)")))
                .containsEntry("kind", "protocol-error").containsEntry("report", "0a1b2c3d");
        assertThat(ProbeCommand.outcome(new BACnetDeviceNotFoundException(new com.monindo.protocol.bacnet.DeviceIdentifier(9)))).containsEntry("kind",
                "device-not-found");
        assertThat(ProbeCommand.outcome(new BACnetOverloadException("x"))).containsEntry("kind", "overload");
        assertThat(ProbeCommand.outcome(new BACnetTransportException("x", new java.io.IOException("y")))).containsEntry("kind",
                "transport-error");
    }
}
