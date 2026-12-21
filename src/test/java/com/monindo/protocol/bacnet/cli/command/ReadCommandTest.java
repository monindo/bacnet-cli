package com.monindo.protocol.bacnet.cli.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Golden;
import com.monindo.protocol.bacnet.cli.TestSite;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReadCommandTest {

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

    @Test
    void readsThePresentValueByDefault() {
        CliRun r = site.run("read", "6001", "ai:1");
        assertEquals(0, r.code(), r.err());
        Golden.check("read.json", r.out());
    }

    @Test
    void readsSeveralPropertiesInATable() {
        CliRun r = site.onTerminal("read", "6001", "AI1", "pv", "units", "name", "sf");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("21.5 degrees-celsius"), r.out());
        assertTrue(r.out().contains("Supply temperature"), r.out());
        assertTrue(r.out().contains("normal"), r.out());
    }

    @Test
    void readsByAddressAndByName() {
        CliRun r = site.run("read", "link:01", "Supply temperature");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("\"device\": 6001"), r.out());
    }

    @Test
    void anUnknownPropertyIsADeviceError() {
        CliRun r = site.run("read", "6001", "ai:1", "priority-array");
        assertEquals(4, r.code(), r.out() + r.err());
        assertTrue(r.err().contains("unknown-property"), r.err());
    }

    @Test
    void aPartialResultExitsWithSix() {
        CliRun r = site.run("--output", "csv", "read", "6001", "ai:1", "pv", "priority-array");
        assertEquals(6, r.code(), r.err());
        assertTrue(r.out().startsWith("object,property,index,value,error\r\n"), r.out());
    }

    @Test
    void readsAPointsFile() throws Exception {
        Path points = dir.resolve("points.csv");
        Files.writeString(points, "object,property\n# a comment\n\"analog-input,1\",pv\nbo:1\nmv:1,state-text\n");
        CliRun r = site.onTerminal("read", "6001", "--points", points.toString());
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("inactive (Off)"), r.out());
        Path yaml = dir.resolve("points.yaml");
        Files.writeString(yaml, "- ai:1\n- object: mv:1\n  property: pv\n");
        r = site.onTerminal("read", "6001", "--points", yaml.toString());
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("1 (Off)"), r.out());
    }

    @Test
    void aDeviceThatDoesNotAnswerExitsWithThree() {
        CliRun r = site.run("read", "6002", "ai:1");
        assertEquals(3, r.code(), r.out() + r.err());
    }

    @Test
    void usageErrors() {
        assertEquals(2, site.run("read", "6001").code());
        assertEquals(2, site.run("read", "6001", "foo:1").code());
        assertEquals(2, site.run("read", "6001", "ai:1", "no-such-property").code());
        assertEquals(2, site.run("read", "6001", "ai:1", "pv", "sf", "--index", "1").code());
        assertEquals(2, site.run("read", "4194303", "ai:1").code());
        assertEquals(2, site.run("read", "6001", "ai:1", "--network", "5").code());
    }
}
