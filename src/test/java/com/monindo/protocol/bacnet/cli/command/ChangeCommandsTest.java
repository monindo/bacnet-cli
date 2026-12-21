package com.monindo.protocol.bacnet.cli.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Golden;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.safety.AuditTrail;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChangeCommandsTest {

    private static final ObjectIdentifier AO1 = new ObjectIdentifier(ObjectType.ANALOG_OUTPUT, 1);
    private static final ObjectIdentifier MV1 = new ObjectIdentifier(ObjectType.MULTI_STATE_VALUE, 1);

    @TempDir
    Path dir;

    private TestSite site;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir);
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private float valve() {
        return ((BACnetValue.Real) site.server().presentValue(AO1)).value();
    }

    private List<String> audit() throws Exception {
        Path f = site.state().resolve(AuditTrail.FILE);
        return Files.exists(f) ? Files.readAllLines(f) : List.of();
    }

    @Test
    void writesWithYesAndRecordsTheAuditLine() throws Exception {
        CliRun r = site.run("--yes", "write", "6001", "ao:1", "42", "--priority", "8");
        assertEquals(0, r.code(), r.err());
        assertEquals(42f, valve());
        Golden.check("write.json", r.out());
        List<String> lines = audit();
        assertEquals(1, lines.size());
        Map<String, Object> line = JsonReader.readObject(lines.get(0));
        assertEquals("bacnet-cli/audit/1", line.get("schema"));
        assertEquals("write", line.get("command"));
        assertEquals("cli", line.get("via"));
        assertEquals(8L, line.get("priority"));
        assertEquals("ok", line.get("result"));
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(
                    site.state().resolve(AuditTrail.FILE))));
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(site.state())));
        }
    }

    @Test
    void aChangeFindsTheObjectOnTheDeviceAndNotInTheCache() throws Exception {
        assertEquals(0, site.run("objects", "6001").code());
        Path cache = site.state().resolve("cache/@none.json");
        String text = Files.readString(cache);
        assertTrue(text.contains("\"Valve\"") && text.contains("\"Pump\""), text);
        // A cache changed by someone else: the name Valve now points at the pump.
        Files.writeString(cache, text.replace("\"Valve\"", "\"was-valve\"").replace("\"Pump\"", "\"Valve\""));
        CliRun read = site.run("read", "6001", "Valve");
        assertTrue(read.out().contains("\"binary-output,1\""), "a read trusts the cache: " + read.out());
        CliRun write = site.run("--yes", "write", "6001", "Valve", "42", "--priority", "8");
        assertEquals(0, write.code(), write.err());
        assertEquals(42f, valve());
    }

    @Test
    void aCommandablePropertyNeedsAPriority() throws Exception {
        CliRun r = site.run("--yes", "write", "6001", "ao:1", "42");
        assertEquals(2, r.code(), r.err());
        assertTrue(r.err().contains("--priority"), r.err());
        assertEquals(0f, valve());
        assertTrue(audit().isEmpty());
    }

    @Test
    void theDefaultPriorityOfTheProfileApplies() throws Exception {
        Files.writeString(site.sites().resolve("plant.yaml"), "default-priority: 10\n");
        CliRun r = site.run("--site", "plant", "--yes", "write", "6001", "ao:1", "12.5");
        assertEquals(0, r.code(), r.err());
        assertEquals(12.5f, valve());
        assertTrue(audit().get(0).contains("\"priority\":10"), audit().get(0));
        assertTrue(audit().get(0).contains("\"site\":\"plant\""), audit().get(0));
    }

    @Test
    void withoutATerminalAndWithoutYesNothingIsSent() throws Exception {
        CliRun r = site.run("write", "6001", "ao:1", "42", "--priority", "8");
        assertEquals(5, r.code(), r.err());
        assertTrue(r.err().contains("--yes"), r.err());
        assertEquals(0f, valve());
        assertTrue(audit().isEmpty());
    }

    @Test
    void theConfirmationDecides() throws Exception {
        site.answer(false);
        assertEquals(5, site.onTerminal("write", "6001", "ao:1", "42", "--priority", "8").code());
        assertEquals(0f, valve());
        assertTrue(site.questions().get(0).contains("write 42 to analog-output,1 present-value at priority 8"),
                site.questions().get(0));
        site.answer(true);
        CliRun r = site.onTerminal("write", "6001", "ao:1", "42", "--priority", "8");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().startsWith("sent: write 42"), r.out());
        assertEquals(42f, valve());
    }

    @Test
    void aDryRunSendsNothing() throws Exception {
        CliRun r = site.run("--dry-run", "write", "6001", "ao:1", "42", "--priority", "8");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("\"dryRun\": true"), r.out());
        assertEquals(0f, valve());
        assertTrue(audit().isEmpty());
        r = site.onTerminal("--dry-run", "relinquish", "6001", "ao:1", "--priority", "8");
        assertTrue(r.out().startsWith("dry run, not sent: relinquish"), r.out());
    }

    @Test
    void theReadOnlyLockRefusesBeforeAnyRequest() throws Exception {
        assertEquals(5, site.run("--read-only", "--yes", "write", "6001", "ao:1", "1", "--priority", "8").code());
        site.env("BACNET_READ_ONLY", "1");
        CliRun r = site.run("--yes", "relinquish", "6001", "ao:1", "--priority", "8");
        assertEquals(5, r.code());
        assertTrue(r.err().contains("BACNET_READ_ONLY"), r.err());
        site.env("BACNET_READ_ONLY", "");
        Files.writeString(site.sites().resolve("locked.yaml"), "read-only: true\n");
        r = site.run("--site", "locked", "--yes", "write", "6001", "ao:1", "1", "--priority", "8");
        assertEquals(5, r.code());
        assertTrue(r.err().contains("locked"), r.err());
        r = site.run("--site", "locked", "--dry-run", "write", "6001", "ao:1", "1", "--priority", "8");
        assertEquals(5, r.code());
        assertEquals(0f, valve());
        assertTrue(audit().isEmpty());
    }

    @Test
    void relinquishReleasesTheSlot() throws Exception {
        assertEquals(0, site.run("--yes", "write", "6001", "ao:1", "42", "--priority", "8").code());
        CliRun p = site.run("priority", "6001", "ao:1");
        assertEquals(0, p.code(), p.err());
        assertTrue(p.out().contains("\"inControl\": 8"), p.out());
        CliRun r = site.run("--yes", "relinquish", "6001", "ao:1", "--priority", "8");
        assertEquals(0, r.code(), r.err());
        assertEquals(0f, valve());
        assertEquals(2, audit().size());
        assertTrue(audit().get(1).contains("\"command\":\"relinquish\""), audit().get(1));
        assertTrue(audit().get(1).contains("\"before\":{\"type\":\"real\",\"value\":42"), audit().get(1));
        assertEquals(2, site.run("--yes", "relinquish", "6001", "ao:1").code());
        assertEquals(4, site.run("--yes", "relinquish", "6001", "ai:1", "--priority", "8").code());
    }

    @Test
    void writesAStateByItsText() throws Exception {
        CliRun r = site.run("--yes", "write", "6001", "mv:1", "manual", "--priority", "9");
        assertEquals(0, r.code(), r.err());
        assertEquals(new BACnetValue.Unsigned(3), site.server().presentValue(MV1));
        r = site.onTerminal("priority", "6001", "mv:1");
        assertTrue(r.out().contains("3 (Manual)"), r.out());
        assertTrue(r.out().contains("<- in control"), r.out());
        assertEquals(2, site.run("--yes", "write", "6001", "mv:1", "Boost", "--priority", "9").code());
    }

    @Test
    void writesANonCommandablePropertyAndAJsonValue() throws Exception {
        CliRun r = site.run("--yes", "write", "6001", "ai:1", "{\"type\":\"boolean\",\"value\":true}", "--property",
                "oos", "--json-value");
        assertEquals(0, r.code(), r.err());
        assertTrue(site.run("read", "6001", "ai:1", "oos").out().contains("\"value\":true"));
        r = site.run("--yes", "write", "6001", "ai:1", "false", "--property", "oos", "--priority", "5");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.err().contains("ignores the priority"), r.err());
    }

    @Test
    void aRefusedWriteIsRecordedWithItsError() throws Exception {
        CliRun r = site.run("--yes", "write", "6001", "ai:1", "1", "--property", "units");
        assertEquals(4, r.code(), r.err());
        assertTrue(audit().get(0).contains("\"result\":\"property:write-access-denied\""), audit().get(0));
    }

    @Test
    void aStateDirectoryThatCannotBeWrittenStopsBeforeTheSend() throws Exception {
        Files.writeString(dir.resolve("file"), "x");
        site.env("BACNET_STATE_DIR", dir.resolve("file").resolve("state").toString());
        CliRun r = site.run("--yes", "write", "6001", "ao:1", "42", "--priority", "8");
        assertEquals(1, r.code(), r.err());
        assertTrue(r.err().contains("nothing was sent"), r.err());
        assertEquals(0f, valve());
        assertFalse(r.out().contains("sent"));
    }
}
