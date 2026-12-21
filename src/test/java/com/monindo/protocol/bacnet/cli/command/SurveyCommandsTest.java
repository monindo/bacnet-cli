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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The commands that survey a site without a change: discover, who-has, ping, objects, props, priority, watch. */
class SurveyCommandsTest {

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
    void discoverListsTheDevicesAndFillsTheCache() throws Exception {
        site.addDevice(6002, (byte) 2, "Air handler");
        CliRun r = site.run("discover", "--wait", "1s");
        assertEquals(0, r.code(), r.err());
        Golden.check("discover.json", r.out());
        Path cache = dir.resolve("state/cache/@none.json");
        assertTrue(Files.exists(cache));
        r = site.onTerminal("discover", "6002-6100", "--wait", "1s", "--deep");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("Air handler"), r.out());
        assertFalse(r.out().contains("Boiler room"), r.out());
        r = site.run("read", "@Air handler", "ai:1");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("\"device\": 6002"), r.out());
        r = site.run("--output", "csv", "discover", "--wait", "1s", "--max", "1");
        assertEquals(6, r.code(), r.err());
        assertEquals(2, r.out().lines().count(), r.out());
    }

    @Test
    void discoverUsageErrors() {
        assertEquals(2, site.run("discover", "--wait", "0s").code());
        assertEquals(2, site.run("discover", "20-10").code());
        assertEquals(2, site.run("discover", "x").code());
        assertEquals(2, site.run("discover", "--max", "0").code());
        assertEquals(2, site.run("discover", "--network", "0").code());
        assertEquals(2, site.run("discover", "--wait", "soon").code());
    }

    @Test
    void whoHasFindsByNameAndByIdentifier() {
        CliRun r = site.run("who-has", "Pump", "--wait", "1s");
        assertEquals(0, r.code(), r.err());
        Golden.check("who-has.json", r.out());
        r = site.onTerminal("who-has", "ai:1", "--wait", "1s");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("Supply temperature"), r.out());
        assertEquals(3, site.run("who-has", "Nothing", "--wait", "1s").code());
    }

    @Test
    void aDeviceNameResolvesByWhoHas() {
        CliRun r = site.run("read", "@Boiler room", "Valve");
        assertEquals(0, r.code(), r.err());
        assertEquals(3, site.run("read", "@Nobody", "ai:1").code());
        assertEquals(3, site.run("read", "6001", "No such point").code());
        assertEquals(2, site.run("read", "@", "ai:1").code());
    }

    @Test
    void pingCountsTheAnswers() throws Exception {
        CliRun r = site.run("ping", "6001", "--count", "2", "--interval", "0s");
        assertEquals(0, r.code(), r.err());
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertEquals(2L, doc.get("answered"));
        r = site.onTerminal("ping", "link:01", "--count", "2", "--interval", "10ms");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("2 sent, 2 answered, 0 lost"), r.out());
        r = site.onTerminal("ping", "6009", "--count", "1");
        assertEquals(3, r.code(), r.err());
        assertEquals(2, site.run("ping", "6001", "--count", "0").code());
        assertEquals(2, site.run("ping", "6001", "--interval", "2m").code());
    }

    @Test
    void objectsListsNamesAndValues() throws Exception {
        CliRun r = site.run("objects", "6001");
        assertEquals(0, r.code(), r.err());
        Golden.check("objects.json", r.out());
        r = site.onTerminal("objects", "6001", "--values");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("21.5 degrees-celsius"), r.out());
        r = site.run("--output", "csv", "objects", "6001", "--type", "ai", "--values");
        assertEquals(0, r.code(), r.err());
        assertEquals(2, r.out().lines().count(), r.out());
        r = site.run("objects", "6001", "--max", "2", "--values");
        assertEquals(6, r.code(), r.err());
        assertTrue(r.out().contains("\"truncated\""), r.out());
        assertEquals(2, site.run("objects", "6001", "--max", "0").code());
        assertEquals(2, site.run("objects", "6001", "--type", "no-type").code());
        // The cache gives the names of the objects to the next commands; --refresh asks the network.
        site.server().close();
        CliRun cached = site.run("read", "6001", "Pump");
        assertTrue(cached.err().contains("binary-output,1"), cached.err());
        CliRun refreshed = site.run("--refresh", "read", "6001", "Pump");
        assertEquals(3, refreshed.code(), refreshed.err());
        assertTrue(refreshed.err().contains("has no object named 'Pump'"), refreshed.err());
    }

    @Test
    void propsReadsEveryProperty() {
        CliRun r = site.run("props", "6001", "ai:1");
        assertEquals(0, r.code(), r.err());
        Golden.check("props.json", r.out());
        r = site.onTerminal("props", "6001", "mv:1");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("[Off, Auto, Manual]"), r.out());
        assertTrue(r.out().contains("1 (Off)"), r.out());
    }

    @Test
    void priorityShowsTheSlots() {
        CliRun r = site.run("priority", "6001", "ao:1");
        assertEquals(0, r.code(), r.err());
        Golden.check("priority.json", r.out());
        r = site.onTerminal("priority", "6001", "bo:1");
        assertEquals(0, r.code(), r.err());
        assertTrue(r.out().contains("default   inactive (Off)  <- in control"), r.out());
        assertEquals(4, site.run("priority", "6001", "ai:1").code());
    }

    @Test
    void watchWritesOneLineForEachChange() throws Exception {
        site.server().updatePresentValue(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1),
                new BACnetValue.Real(22f));
        CliRun r = site.run("--output", "jsonl", "watch", "6001", "ai:1", "bo:1", "--duration", "1s");
        assertEquals(0, r.code(), r.err());
        List<String> lines = r.out().lines().toList();
        assertTrue(lines.size() >= 2, r.out());
        Map<String, Object> first = JsonReader.readObject(lines.get(0));
        assertEquals("bacnet-cli/watch/1", first.get("schema"));
        r = site.onTerminal("watch", "6001", "ai:1", "--duration", "1s");
        assertTrue(r.out().contains("22 degrees-celsius"), r.out());
        r = site.run("--output", "csv", "watch", "6001", "ai:1", "--duration", "1s", "--poll", "1s");
        assertTrue(r.out().startsWith("time,device,object,property,value,error,source\r\n"), r.out());
        assertEquals(2, site.run("watch", "6001", "ai:1", "--duration", "0s").code());
        assertEquals(2, site.run("watch", "6001", "ai:1", "--poll", "0s").code());
        assertEquals(2, site.run("--output", "json", "watch", "6001", "ai:1").code());
    }
}
