package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.CliRun;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a client can do to {@code serve} beyond a write: files, objects made from the network, silence and restart. */
class ServeControlTest {

    private static final String HERE = "[127.0.0.1]";
    private static final String NOBODY = "[192.0.2.1]";
    private static final String PASSWORD = "s3cret-word";

    @TempDir
    Path dir;
    private ServeSite site;

    @BeforeEach
    void site() throws Exception {
        site = new ServeSite(dir, Map.of("BACNET_DEVICE_PASSWORD", PASSWORD));
    }

    private Path file(String name, String text) throws Exception {
        return Files.writeString(dir.resolve(name), text);
    }

    @Test
    void aClientReadsTheFilesAndWritesOnlyAWritableOneFromAPermittedAddress() throws Exception {
        file("report.csv", "a;b\n1;2\n");
        file("new.txt", "changed");
        String yaml = """
                device: {instance: 260301, name: Files}
                writes: {allow-from: %s}
                objects:
                  - {id: file:1, name: Report, description: Daily, file: {path: report.csv, type: text/csv}}
                  - {id: file:2, name: Inbox, writable: true, file: {max-size: 16}}
                """;
        Path got = dir.resolve("got");
        try (Serve serve = site.start(yaml.formatted(HERE))) {
            CliRun r = site.cli("file", "get", site.at(), "file:1", got.toString());
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(got).hasContent("a;b\n1;2\n");
            assertThat(site.cli("read", site.at(), "file:1", "file-type", "read-only").out()).contains("text/csv",
                    "true");
            assertThat(site.cli("file", "put", site.at(), "file:1", dir.resolve("new.txt").toString()).code())
                    .as("a file is read-only by default").isNotZero();
            r = site.cli("file", "put", site.at(), "file:2", dir.resolve("new.txt").toString());
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(new String(serve.serverOf(260301).orElseThrow().fileContent(
                    com.monindo.protocol.bacnet.ObjectIdentifier.of(com.monindo.protocol.bacnet.ObjectType.FILE, 2)),
                    java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("changed");
            Files.writeString(dir.resolve("new.txt"), "short");
            r = site.cli("file", "put", site.at(), "file:2", dir.resolve("new.txt").toString());
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(new String(serve.serverOf(260301).orElseThrow().fileContent(
                    com.monindo.protocol.bacnet.ObjectIdentifier.of(com.monindo.protocol.bacnet.ObjectType.FILE, 2)),
                    java.nio.charset.StandardCharsets.UTF_8)).as("the file is shorter now").isEqualTo("short");
            assertThat(site.cli("write", site.at(), "file:1", "0", "file-size").code()).as("not writable").isNotZero();
            Files.writeString(dir.resolve("new.txt"), "more than sixteen bytes");
            assertThat(site.cli("file", "put", site.at(), "file:2", dir.resolve("new.txt").toString()).code())
                    .as("max-size").isNotZero();

            file("report.csv", "a;b\n3;4\n");
            assertThat(serve.reload(site.config(yaml.formatted(HERE)))).isEqualTo(Serve.Reload.DONE);
            Files.delete(got);
            assertThat(site.cli("file", "get", site.at(), "file:1", got.toString()).code()).isZero();
            assertThat(got).hasContent("a;b\n3;4\n");
            assertThat(dir.resolve("report.csv")).as("serve never writes a file").hasContent("a;b\n3;4\n");
            assertThat(serve.reload(site.config(yaml.formatted(HERE)))).isEqualTo(Serve.Reload.UNCHANGED);

            assertThat(serve.reload(site.config(yaml.formatted(NOBODY)))).isEqualTo(Serve.Reload.DONE);
            file("new.txt", "x");
            assertThat(site.cli("file", "put", site.at(), "file:2", dir.resolve("new.txt").toString()).code())
                    .as("another address").isEqualTo(4);
        }
    }

    private static final String VALUES = """
            device: {instance: 260302, name: Objects}
            writes: {allow-from: [127.0.0.1]}
            %s
            objects:
              - {id: av:1, name: Mine, value: 5}
            """;

    @Test
    void nobodyCreatesOrDeletesAnObjectByDefault() throws Exception {
        for (String section : new String[] {"", "object-management: {allow-from: " + NOBODY + "}"}) {
            try (Serve serve = site.start(VALUES.formatted(section))) {
                assertThat(site.cli("create", site.at(), "analog-value", "--instance", "7").code()).as(section).isEqualTo(4);
                assertThat(site.cli("delete", site.at(), "av:1").code()).as(section).isEqualTo(4);
                assertThat(serve.objects(260302)).as("the device and av:1").hasSize(2);
            }
        }
    }

    @Test
    void aPermittedClientCreatesWritesAndDeletesItsObjectsAndNeverThoseOfTheFile() throws Exception {
        Files.createDirectories(dir.resolve("kept"));
        String yaml = VALUES.formatted("state-dir: kept\nobject-management: {allow-from: " + HERE
                + ", max-objects: 2}");
        try (Serve serve = site.start(yaml)) {
            assertThat(site.lines.toString()).contains("objects: created and deleted from 127.0.0.1, at most 2");
            CliRun r = site.cli("create", site.at(), "analog-value", "--instance", "7");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(site.cli("create", site.at(), "binary-value", "--instance", "7").code()).isZero();
            assertThat(site.cli("create", site.at(), "binary-value", "--instance", "8").code()).as("max-objects").isEqualTo(4);
            assertThat(site.cli("create", site.at(), "analog-input", "--instance", "8").code()).as("a value only").isNotZero();
            assertThat(site.cli("delete", site.at(), "av:1").code()).as("an object of the file").isEqualTo(4);
            r = site.cli("write", site.at(), "av:7", "12.5");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(site.cli("write", site.at(), "av:1", "12.5").code()).as("not writable").isEqualTo(4);
            assertThat(site.cli("delete", site.at(), "bv:7").code()).isZero();
            assertThat(serve.reload(site.config(yaml + "  - {id: av:7, name: Late}\n")))
                    .as("the network holds the identifier").isEqualTo(Serve.Reload.RESTART_NEEDED);
            assertThat(site.lines.toString()).contains("created from the network");
        }
        try (Serve serve = site.start(yaml)) {
            assertThat(site.cli("read", site.at(), "av:7").out()).as("kept in the state file").contains("12.5");
            assertThat(serve.objects(260302)).as("the device, av:1 and av:7").hasSize(3);
        }
    }

    private static final String CONTROLLED = """
            device: {instance: 260303, name: Controlled}
            writes: {allow-from: [127.0.0.1]}
            %s
            objects:
              - {id: av:1, name: Level, value: 5, writable: true}
            """;

    @Test
    void nobodySilencesOrRestartsADeviceByDefaultNorWithAWrongPassword() throws Exception {
        file("password", "another\n");
        for (String section : new String[] {"", "device-control: {allow-from: " + NOBODY + "}",
            "device-control: {allow-from: " + HERE + ", password: {file: password}}"}) {
            try (Serve serve = site.start(CONTROLLED.formatted(section))) {
                assertThat(site.cli("dcc", site.at(), "disable", "--duration", "1").code()).as(section).isEqualTo(4);
                assertThat(site.cli("reinit", site.at(), "warmstart").code()).as(section).isEqualTo(4);
                assertThat(site.cli("read", site.at(), "av:1").code()).isZero();
                assertThat(site.lines.toString()).doesNotContain("restart:", "another");
            }
        }
    }

    @Test
    void aPermittedClientSilencesAndRestartsTheDevice() throws Exception {
        file("password", PASSWORD + "\n");
        try (Serve serve = site.start(CONTROLLED.formatted("device-control: {allow-from: " + HERE
                + ", password: {file: password}}"))) {
            assertThat(site.cli("write", site.at(), "av:1", "9", "--priority", "8").code()).isZero();
            assertThat(site.cli("dcc", site.at(), "disable", "--duration", "5").code()).isZero();
            assertThat(site.cli("--device-timeout", "300ms", "read", site.at(), "av:1").code()).isNotZero();
            CliRun r = site.cli("reinit", site.at(), "coldstart", "--instance", "260303");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(ServeSite.eventually(() -> site.lines.toString().contains("restart: device 260303: done")))
                    .as(site.lines.toString()).isTrue();
            assertThat(site.cli("read", site.at(), "av:1").out()).as("it answers, with its first value")
                    .contains("5.0");
            assertThat(serve.metrics()).contains("bacnet_serve_restarts_total 1");
            assertThat(site.lines.toString()).contains("with the password").doesNotContain(PASSWORD);
        }
    }

    @Test
    void aRestartOfOneDeviceBehindTheGatewayLeavesTheOthersAlone() throws Exception {
        file("room.txt", "21.5");
        try (Serve serve = site.start("""
                gateway: {instance: 260310, name: Gateway, network: 1, virtual-network: 4001}
                writes: {allow-from: [127.0.0.1]}
                device-control: {allow-from: [127.0.0.1]}
                devices:
                  - device: {instance: 260311, name: One}
                    objects:
                      - {id: av:1, name: Level, value: 5, writable: true}
                      - {id: ai:1, name: Room, source: {file: room.txt, every: 1s}}
                  - device: {instance: 260312, name: Two}
                    objects: [{id: av:1, name: Level, value: 5, writable: true}]
                """)) {
            for (String device : new String[] {"260311", "260312"}) {
                CliRun w = site.cli("write", device, "av:1", "9", "--priority", "8");
                assertThat(w.code()).as(w.err()).isZero();
            }
            for (int i = 1; i <= 2; i++) {
                assertThat(site.cli("reinit", "260311", "warmstart").code()).isZero();
                int n = i;
                assertThat(ServeSite.eventually(() -> serve.metrics().contains("bacnet_serve_restarts_total " + n)))
                        .as(site.lines.toString()).isTrue();
            }
            assertThat(site.cli("read", "260311", "av:1").out()).contains("5.0");
            assertThat(site.cli("read", "260312", "av:1").out()).contains("9.0");
            assertThat(ServeSite.eventually(() -> site.cli("read", "260311", "ai:1").out().contains("21.5"))).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "objects: [{id: file:1, name: F}]|a File object needs 'file'",
        "objects: [{id: file:1, name: F, file: {}}]|only a writable file can start empty",
        "objects: [{id: file:1, name: F, file: {path: none}}]|does not exist",
        "objects: [{id: file:1, name: F, file: {path: .}}]|is not a regular file",
        "objects: [{id: file:1, name: F, file: {path: five, max-size: 4}}]|is larger than 4 bytes",
        "objects: [{id: file:1, name: F, file: {path: five, max-size: 2000000}}]|max-size",
        "objects: [{id: file:1, name: F, writable: true, priorities: [8], file: {}}]|'priorities' does not apply",
        "objects: [{id: file:1, name: F, writable: true, on-write: {exec: [x]}, file: {}}]|'on-write' does not apply",
        "objects: [{id: file:1, name: F, value: 3, file: {path: five}}]|'value' does not apply",
        "objects: [{id: ai:1, name: A, file: {path: five}}]|'file' does not apply",
        "device-control: {password: {prompt: true}}|give { file: <path> } or { env: <NAME> }",
        "device-control: {allow-from: [host.example]}|is not an IP address",
        "object-management: {max-objects: 0}|max-objects",
        "object-management: {any: 1}|any"})
    void aBadSectionIsRefused(String section, String message) throws Exception {
        file("five", "12345");
        String yaml = "device: {instance: 1, name: D}\n" + section
                + (section.startsWith("objects") ? "" : "\nobjects: [{id: av:1, name: A}]") + "\n";
        assertThatThrownBy(() -> site.config(yaml)).isInstanceOf(CliException.class).hasMessageContaining(message);
    }

    @Test
    void theStateFileMustHoldTheFilesAndTheEventLogs() {
        StringBuilder yaml = new StringBuilder("device: {instance: 1, name: D}\nstate-dir: .\nobjects:\n");
        for (int i = 1; i <= 42; i++) {
            yaml.append("  - {id: el:").append(i).append(", name: E").append(i).append("}\n");
        }
        assertThat(site.config(yaml.toString()).devices()).hasSize(1);
        yaml.append("  - {id: file:1, name: F, writable: true, file: {}}\n");
        assertThatThrownBy(() -> site.config(yaml.toString())).isInstanceOf(CliException.class)
                .hasMessageContaining("of its state file");
        assertThat(site.config(yaml.toString().replace("state-dir: .\n", "")).devices()).hasSize(1);

        StringBuilder trends = new StringBuilder("device: {instance: 1, name: D}\nstate-dir: .\nobjects:\n"
                + "  - {id: ai:1, name: A, value: 1}\n");
        for (int i = 1; i <= 100; i++) {
            trends.append("  - {id: tl:").append(i).append(", name: T").append(i)
                    .append(", log: {object: ai:1, buffer: 1440}}\n");
        }
        assertThat(site.config(trends.toString()).devices()).hasSize(1);
        assertThatThrownBy(() -> site.config(trends.toString().replace("1440", "10000")))
                .isInstanceOf(CliException.class).hasMessageContaining("smaller 'buffer'");
    }
}
