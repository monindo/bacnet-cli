package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.config.ProfileText;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.sctest.TestPki;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SiteCommandTest {

    @TempDir
    Path dir;

    @Test
    void addListShowUseRemove() throws Exception {
        try (TestSite site = TestSite.empty(dir)) {
            CliRun r = site.runWithoutTimeouts("--bind", "192.0.2.10", "--port", "47809", "--broadcast", "192.0.2.255",
                    "--bbmd", "192.0.2.1:47808", "--ttl", "60", "--timeout", "2s", "--retries", "1",
                    "site", "add", "plant", "--default-priority", "12");
            assertThat(r.code()).as(r.err()).isZero();
            Path file = site.sites().resolve("plant.yaml");
            assertThat(JsonReader.readObject(r.out())).containsEntry("action", "add").containsEntry("site", "plant");
            if (SecureFiles.posix(file)) {
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
            }
            r = site.run("site", "show", "plant");
            Map<String, Object> show = JsonReader.readObject(r.out());
            assertThat(show).containsEntry("readOnly", false).containsEntry("defaultPriority", 12L)
                    .containsEntry("timeout", "2s").containsEntry("retries", 1L);
            Map<?, ?> network = (Map<?, ?>) show.get("network");
            assertThat(network.get("bind")).isEqualTo("192.0.2.10");
            assertThat(network.get("port")).isEqualTo(47809L);
            assertThat(((Map<?, ?>) show.get("foreignDevice")).get("ttl")).isEqualTo(60L);

            assertThat(site.run("site", "add", "plant").code()).isEqualTo(2);
            assertThat(site.run("--bind", "192.0.2.11", "site", "add", "plant", "--force").code()).isZero();
            assertThat(site.run("--read-only", "--bind", "192.0.2.12", "site", "add", "locked").code()).isZero();
            r = site.run("--bind", "192.0.2.13", "site", "add", "locked", "--force");
            assertThat(r.code()).isEqualTo(5);
            assertThat(r.err()).contains("read-only");
            assertThat(site.run("site", "remove", "locked").code()).isEqualTo(5);

            r = site.run("site", "list");
            List<?> sites = (List<?>) JsonReader.readObject(r.out()).get("sites");
            assertThat(sites).hasSize(2);
            assertThat(site.onTerminal("site", "list").out()).contains("plant", "locked");
            assertThat(site.run("site", "show").code()).isEqualTo(2);
            assertThat(site.run("site", "use", "plant").code()).isZero();
            assertThat(JsonReader.readObject(site.run("site", "list").out())).containsEntry("default", "plant");
            r = site.onTerminal("site", "show");
            assertThat(r.out()).contains("network.bind", "192.0.2.11");
            assertThat(site.run("read", "6001", "ai:1").err()).doesNotContain("no network interface");
            r = site.onTerminal("site", "remove", "plant");
            assertThat(r.code()).isZero();
            assertThat(r.out()).contains("no default site");
            assertThat(file).doesNotExist();
            assertThat(site.run("site", "remove", "plant").code()).isEqualTo(2);
            assertThat(site.run("site", "use", "plant").code()).isEqualTo(2);
            assertThat(site.run("site").code()).isEqualTo(2);
            assertThat(site.onTerminal("site", "list").err()).doesNotContain("no site profile");
        }
    }

    @Test
    void wrongValuesAreRefusedBeforeTheFileIsWritten() throws Exception {
        try (TestSite site = TestSite.empty(dir)) {
            for (String[] args : List.of(new String[] {"--bind", "not-an-ip", "site", "add", "a"},
                    new String[] {"--broadcast", "192.0.2.300", "site", "add", "a"},
                    new String[] {"--port", "70000", "site", "add", "a"},
                    new String[] {"--ttl", "60", "site", "add", "a"},
                    new String[] {"--bbmd", "192.0.2.1", "--ttl", "0", "site", "add", "a"},
                    new String[] {"--bbmd", "192.0.2.1", "--ttl", "29", "site", "add", "a"},
                    new String[] {"--timeout", "5m", "site", "add", "a"},
                    new String[] {"--retries", "11", "site", "add", "a"},
                    new String[] {"site", "add", "a", "--default-priority", "17"},
                    new String[] {"site", "add", "../escape"},
                    new String[] {"--sc-profile", dir.resolve("none.yaml").toString(), "site", "add", "a"})) {
                CliRun r = site.runWithoutTimeouts(args);
                assertThat(r.code()).as(String.join(" ", args)).isEqualTo(2);
                assertThat(r.err()).doesNotContain("should be specified only once");
            }
            assertThat(site.sites().resolve("a.yaml")).doesNotExist();
        }
    }

    @Test
    void aBacnetScFileBecomesASectionWithAbsolutePathsAndAUuid() throws Exception {
        TestPki pki = TestPki.shared();
        TestPki.Identity id = pki.valid("cli");
        Path scDir = Files.createDirectories(dir.resolve("sc"));
        Files.copy(id.cert(), scDir.resolve("node.pem"));
        Files.copy(id.key(), scDir.resolve("node.key"));
        Files.copy(pki.ca(), scDir.resolve("ca.pem"));
        Path sc = scDir.resolve("sc.yaml");
        Files.writeString(sc, "hubs: [wss://192.0.2.1:4443]\ncertificate: node.pem\nkey: { file: node.key }\n"
                + "ca: [ca.pem]\n");
        try (TestSite site = TestSite.empty(dir.resolve("site"))) {
            CliRun r = site.run("--sc-profile", sc.toString(), "site", "add", "secure");
            assertThat(r.code()).as(r.err()).isZero();
            Map<?, ?> s = (Map<?, ?>) JsonReader.readObject(site.run("site", "show", "secure").out())
                    .get("secureConnect");
            assertThat(s.get("certificate")).isEqualTo(scDir.resolve("node.pem").toAbsolutePath().toString());
            assertThat((String) s.get("deviceUuid")).hasSize(36);
            CliRun doctor = site.run("--site", "secure", "doctor", "--wait", "1s");
            assertThat(doctor.out()).contains("\"certificate node.pem\"");
        }
    }

    @Test
    void textsAreQuotedSoThatNoValueAddsAKey() {
        assertThat(ProfileText.quote("a\"b\\c\nd: e\u0085\u2028\ufeff")).isEqualTo(
                "\"a\\\"b\\\\c\\u000ad: e\\u0085\\u2028\\ufeff\"");
        assertThat(ProfileText.quote("x\ud800y")).isEqualTo("\"x\\ufffdy\"");
        assertThat(ProfileText.quote("é😀")).isEqualTo("\"é😀\"");
    }
}
