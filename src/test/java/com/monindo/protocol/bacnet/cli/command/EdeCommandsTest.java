package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Golden;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.ede.Ede;
import com.monindo.protocol.bacnet.ede.EdeReadOptions;
import com.monindo.protocol.bacnet.ede.EdeSet;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EdeCommandsTest {

    @TempDir
    Path dir;

    @Test
    void exportWritesTheSetOfADevice() throws Exception {
        Path out = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            CliRun r = site.run("ede", "export", "6001", "--dir", out.toString(), "--prefix", "Plant");
            assertThat(r.code()).as(r.err()).isZero();
            Golden.check("ede-export.json", r.out().replace(out.toString().replace("\\", "\\\\"), "DIR"));
            EdeSet set = Ede.readSet(out, "Plant", EdeReadOptions.of(StandardCharsets.UTF_8));
            assertThat(set.document().points()).hasSize(5);
            assertThat(set.warnings()).isEmpty();
            r = site.run("ede", "export", "6001", "--dir", out.toString(), "--prefix", "Plant");
            assertThat(r.code()).isEqualTo(2);
            assertThat(r.err()).contains("--force");
            r = site.onTerminal("ede", "export", "6001", "--dir", out.toString(), "--prefix", "Plant", "--force");
            assertThat(r.code()).isZero();
            assertThat(r.out()).contains("6001", "5", "ok");
        }
    }

    @Test
    void exportMergesSeveralDevicesAndReportsTheFailures() throws Exception {
        Path out = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            site.addDevice(6002, (byte) 2, "Annex");
            CliRun r = site.run("ede", "export", "6001", "6002", "4321", "--dir", out.toString(), "--prefix", "Site");
            assertThat(r.code()).as(r.err()).isEqualTo(6);
            Map<String, Object> doc = JsonReader.readObject(r.out());
            assertThat(doc.get("points")).isEqualTo(10L);
            assertThat((List<?>) doc.get("devices")).hasSize(3);
            EdeSet set = Ede.readSet(out, "Site", EdeReadOptions.of(StandardCharsets.UTF_8));
            assertThat(set.document().header().projectName()).isEqualTo("Site");
            assertThat(set.stateTexts()).hasSize(2);
            r = site.run("ede", "export", "--all", "--wait", "1s", "--dir", out.toString(), "--prefix", "All");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(JsonReader.readObject(r.out()).get("points")).isEqualTo(10L);
            r = site.run("ede", "export", "6001", "--max-points", "2", "--dir", out.toString(), "--prefix", "Cut");
            assertThat(r.code()).isEqualTo(6);
            assertThat(r.err()).contains("--max-points");
        }
    }

    @Test
    void exportRefusesWrongArguments() throws Exception {
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            String d = dir.toString();
            assertThat(site.run("ede", "export", "--dir", d, "--prefix", "P").code()).isEqualTo(2);
            assertThat(site.run("ede", "export", "6001", "--all", "--dir", d, "--prefix", "P").code()).isEqualTo(2);
            assertThat(site.run("ede", "export", "6001", "--wait", "2s", "--dir", d, "--prefix", "P").code())
                    .isEqualTo(2);
            assertThat(site.run("ede", "export", "6001", "--dir", d, "--prefix", "a/b").code()).isEqualTo(2);
            assertThat(site.run("ede", "export", "6001", "--max-points", "0", "--dir", d, "--prefix", "P").code())
                    .isEqualTo(2);
            assertThat(site.run("ede", "export", "4321", "--dir", d, "--prefix", "P").code()).isEqualTo(3);
            assertThat(site.run("ede").code()).isEqualTo(2);
        }
        try (TestSite empty = TestSite.empty(dir.resolve("empty"))) {
            CliRun r = empty.run("ede", "export", "--all", "--wait", "1s", "--dir", dir.toString(), "--prefix", "P");
            assertThat(r.code()).isEqualTo(3);
        }
    }

    @Test
    void checkReportsWarningsIssuesAndRefusals() throws Exception {
        Path out = dir.resolve("ede");
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            assertThat(site.run("ede", "export", "6001", "--dir", out.toString(), "--prefix", "Plant").code())
                    .isZero();
            CliRun r = site.run("ede", "check", out.toString(), "Plant");
            assertThat(r.code()).as(r.out()).isZero();
            Golden.check("ede-check.json", r.out().replace(out.toString().replace("\\", "\\\\"), "DIR"));
            r = site.onTerminal("ede", "check", out.toString(), "Plant");
            assertThat(r.out()).contains("Boiler room");
            assertThat(r.err()).contains("1 devices, 5 points, 0 warnings, 0 issues");

            Path ede = out.resolve("Plant_EDE.csv");
            List<String> lines = new java.util.ArrayList<>(Files.readAllLines(ede, StandardCharsets.UTF_8));
            String clean = String.join("\n", lines) + "\n";
            lines.replaceAll(l -> name(l, "Supply temperature") ? column(l, 15, "95")
                    : name(l, "Pump") ? column(l, 3, "Valve") : l);
            Files.write(ede, lines, StandardCharsets.UTF_8);
            r = site.run("ede", "check", out.toString(), "Plant");
            assertThat(r.code()).as(r.out() + r.err()).isEqualTo(6);
            Map<String, Object> doc = JsonReader.readObject(r.out());
            assertThat(doc).containsEntry("result", "issues");
            assertThat((List<?>) doc.get("warnings")).isNotEmpty();
            assertThat((List<?>) doc.get("issues")).isNotEmpty();
            r = site.onTerminal("ede", "check", out.toString(), "Plant");
            assertThat(r.out()).contains("warning: Plant_EDE.csv, row ", "unit code not listed",
                    "issue: device 6001, binary-output,1, column 3: duplicate-name");
            assertThat(site.run("ede", "check", out.toString(), "Plant", "--strict").code()).isEqualTo(2);
            Files.writeString(ede, clean);

            Files.writeString(ede, "not an EDE file\n");
            r = site.run("ede", "check", out.toString(), "Plant");
            assertThat(r.code()).isEqualTo(2);
            assertThat(r.err()).contains("refused");
            assertThat(site.run("ede", "check", dir.resolve("none").toString(), "Plant").code()).isEqualTo(2);
            assertThat(site.run("ede", "check", out.toString(), "Plant", "--charset", "nope").code()).isEqualTo(2);
            assertThat(site.run("ede", "check", out.toString(), "Other").code()).isEqualTo(2);
        }
    }

    private static boolean name(String line, String name) {
        String[] f = line.split(";", -1);
        return f.length > 2 && f[2].equals(name);
    }

    private static String column(String line, int column, String value) {
        String[] f = line.split(";", -1);
        f[column - 1] = value;
        return String.join(";", f);
    }
}
