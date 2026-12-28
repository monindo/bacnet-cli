package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** More of the integrator tools: probe of a richer device, passwords of a profile, the failure texts. */
class SiteToolsMoreTest {

    @TempDir
    Path dir;

    @Test
    void aProbeOfADeviceWithEventsAndTrendLogsChecksThem() throws Exception {
        try (TestSite site = new TestSite(dir.resolve("site")).directory(dir)) {
            site.addDevice(6002, (byte) 2, "Air handler", b -> b
                    .alarmAcknowledgementPolicy(AlarmAcknowledgementPolicy.allowAll()),
                    LocalObject.trendLog(1, "Supply log").bufferSize(50).build(),
                    LocalObject.binaryValue(1, "Fan").build(),
                    LocalObject.multiStateInput(1, "Stage", 3).build(),
                    LocalObject.analogValue(1, "Alarm point").eventReporting(LocalObject.EventReporting.alarm(1,
                            EventType.OUT_OF_RANGE, 100)).build());
            CliRun r = site.run("probe", "6002", "--wait", "1s", "--max-objects", "2");
            assertThat(r.code()).as(r.err()).isZero();
            Map<String, Object> report = JsonReader.readObject(r.out());
            for (Object o : (List<?>) report.get("checks")) {
                Map<?, ?> c = (Map<?, ?>) o;
                if (List.of("events", "trend-logs", "object-properties").contains(c.get("check"))) {
                    assertThat(c.get("outcome")).as(c.toString()).isEqualTo("pass");
                }
            }
            assertThat(r.out()).contains("\"checked\": 2");
            ScriptedDevice bad = site.addScripted(6003, (byte) 3);
            bad.malformed(com.monindo.protocol.bacnet.PropertyIdentifier.of(255));
            CliRun table = site.onTerminal("--anomaly-reports", "probe", "6003", "--wait", "1s");
            assertThat(table.code()).as(table.err()).isZero();
            assertThat(table.out()).contains("fail", "device,6003 property 255", "protocol-error",
                    "anomaly reports");
        }
    }

    @Test
    void aPasswordComesFromAFileThatTheProfileNames() throws Exception {
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            ScriptedDevice device = site.addScripted(6003, (byte) 3).password("from-file")
                    .file(1, "x\n".getBytes(StandardCharsets.UTF_8));
            Path secret = dir.resolve("device.pass");
            Files.writeString(secret, "from-file\n");
            Files.writeString(site.sites().resolve("plant.yaml"), "passwords:\n  \"6003\": { file: \"" + secret
                    + "\" }\n  default: { env: OTHER_PASSWORD }\n");
            CliRun r = site.run("--site", "plant", "--yes", "backup", "6003", "--dir", dir.resolve("set").toString());
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(device.received).contains("reinit 2 with password");
            CliRun log = site.run("--site", "plant", "audit", "log");
            assertThat(log.out()).contains("\"password\": \"file\"").doesNotContain("from-file");
            CliRun missing = site.run("--site", "plant", "--yes", "reinit", "6001", "warmstart");
            assertThat(missing.code()).isEqualTo(2);
            assertThat(missing.err()).contains("OTHER_PASSWORD").doesNotContain("from-file");
        }
    }

    @Test
    void anArgumentThatStartsWithAnAtSignIsNeverAFileOfArguments() throws Exception {
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            Path file = dir.resolve("Boiler");
            Files.writeString(file, "--help\n");
            CliRun r = site.run("read", "@" + file, "ai:1");
            assertThat(r.out()).doesNotContain("Usage:");
            assertThat(r.err()).doesNotContain("Usage:").contains("no device has the name '" + file + "'");
            assertThat(r.code()).isIn(2, 3);
        }
    }

    @Test
    void aFailureHasAKindATextAndAnExitCode() {
        BACnetErrorException denied = new BACnetErrorException(new BACnetError(ErrorClass.SERVICES,
                ErrorCode.SERVICE_REQUEST_DENIED), 12, null);
        assertThat(Failure.text(denied)).isEqualTo("services:service-request-denied");
        assertThat(Failure.json(denied)).containsEntry("kind", "error").containsEntry("code",
                "service-request-denied");
        assertThat(Failure.unsupported(denied)).isTrue();
        BACnetRejectException reject = new BACnetRejectException(RejectReason.UNRECOGNIZED_SERVICE);
        assertThat(Failure.text(reject)).isEqualTo("reject:unrecognized-service");
        assertThat(Failure.json(reject)).containsEntry("reason", "unrecognized-service");
        assertThat(Failure.unsupported(reject)).isTrue();
        BACnetAbortException abort = new BACnetAbortException(AbortReason.SEGMENTATION_NOT_SUPPORTED, true);
        assertThat(Failure.text(abort)).isEqualTo("abort:segmentation-not-supported");
        assertThat(Failure.json(abort)).containsEntry("kind", "abort");
        assertThat(Failure.unsupported(abort)).isFalse();
        BACnetTimeoutException timeout = new BACnetTimeoutException("t", 3);
        assertThat(Failure.text(timeout)).isEqualTo("timeout");
        assertThat(Failure.json(timeout)).containsOnlyKeys("kind");
        assertThat(Failure.unsupported(new BACnetErrorException(new BACnetError(ErrorClass.OBJECT,
                ErrorCode.UNKNOWN_OBJECT), 12, null))).isFalse();
        assertThat(Failure.exit(0, (BACnetTimeoutException) null)).isZero();
        assertThat(Failure.exit(2, timeout)).isEqualTo(ExitCode.PARTIAL.code());
        assertThat(Failure.exit(0, timeout)).isEqualTo(ExitCode.of(timeout).code());
    }

    @Test
    void routersFindsTheGatewayOfASimulation() throws Exception {
        Path ede = dir.resolve("ede");
        try (TestSite source = new TestSite(dir.resolve("source"))) {
            assertThat(source.run("ede", "export", "6001", "--dir", ede.toString(), "--prefix", "Plant").code())
                    .isZero();
        }
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            TestSite.Running sim = site.start("sim", "--ede", ede.toString(), "--prefix", "Plant", "--gateway",
                    "7000", "--network", "5", "--virtual-network", "6", "--duration", "6s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            CliRun r = site.run("routers", "--wait", "1s");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(r.out()).contains("\"networks\"", "6");
            CliRun table = site.onTerminal("routers", "--wait", "1s");
            assertThat(table.out()).contains("6");
            CliRun survey = site.run("survey", "--wait", "1s", "--deep");
            assertThat(survey.code()).as(survey.err()).isZero();
            assertThat(survey.out()).contains("\"routers\"");
            sim.end();
        }
    }
}
