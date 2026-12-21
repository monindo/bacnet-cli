package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.sctest.TestPki;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** The settings of a run: options, then environment, then the site profile, then the defaults. */
class SessionTest {

    @TempDir
    Path dir;

    private final Map<String, String> env = new HashMap<>();

    private Session session(String... args) {
        env.putIfAbsent("BACNET_CONFIG_DIR", dir.resolve("config").toString());
        env.putIfAbsent("BACNET_STATE_DIR", dir.resolve("state").toString());
        RootCommand root = new RootCommand();
        new CommandLine(root).parseArgs(args);
        Host host = Host.of(env, dir, "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        return new Context(new StringWriter(), new StringWriter(), false, root, host).session();
    }

    private void profile(String name, String text) throws Exception {
        Path sites = Files.createDirectories(dir.resolve("config/sites"));
        Files.writeString(sites.resolve(name + ".yaml"), text);
    }

    @Test
    void theDefaultsApplyWithoutAProfile() {
        NetworkSettings s = session().network();
        assertThat(s.bind()).isEmpty();
        assertThat(s.port()).isEqualTo(47808);
        assertThat(s.timeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(s.retries()).isEqualTo(2);
        assertThat(session().profile()).isEmpty();
        assertThat(session().siteName()).isEqualTo("@none");
        assertThat(session().readOnlyReason()).isEmpty();
        assertThatThrownBy(() -> session().client()).isInstanceOfSatisfying(CliException.class,
                e -> assertThat(e.getMessage()).contains("no network interface chosen"));
    }

    @Test
    void theOptionWinsOverTheEnvironmentAndTheProfile() throws Exception {
        profile("plant", """
                network: { bind: 192.0.2.10, port: 47809, broadcast: 192.0.2.255 }
                foreign-device: { bbmd: 192.0.2.1 }
                timeouts: { apdu: 1s, retries: 4 }
                """);
        profile("lab", "network: { bind: 198.51.100.10 }\n");
        env.put("BACNET_SITE", "lab");
        assertThat(session().network().bind().orElseThrow().getHostAddress()).isEqualTo("198.51.100.10");
        NetworkSettings s = session("--site", "plant").network();
        assertThat(s.port()).isEqualTo(47809);
        assertThat(s.broadcast().orElseThrow().getHostAddress()).isEqualTo("192.0.2.255");
        assertThat(s.foreignDevice().orElseThrow().timeToLive()).isEqualTo(Duration.ofSeconds(300));
        assertThat(s.timeout()).isEqualTo(Duration.ofSeconds(1));
        assertThat(s.retries()).isEqualTo(4);
        s = session("--site", "plant", "--bind", "192.0.2.20", "--port", "0", "--broadcast", "192.0.2.255:47810",
                "--bbmd", "192.0.2.2:47809", "--ttl", "60", "--timeout", "250ms", "--retries", "0").network();
        assertThat(s.bind().orElseThrow().getHostAddress()).isEqualTo("192.0.2.20");
        assertThat(s.port()).isZero();
        assertThat(s.broadcastPort()).hasValue(47810);
        assertThat(s.foreignDevice().orElseThrow().bbmd().getPort()).isEqualTo(47809);
        assertThat(s.timeout()).isEqualTo(Duration.ofMillis(250));
        assertThat(s.retries()).isZero();
    }

    @Test
    void wrongValuesAreUsageErrors() {
        usage(() -> session("--port", "70000").network());
        usage(() -> session("--timeout", "1h").network());
        usage(() -> session("--timeout", "soon").network());
        usage(() -> session("--retries", "11").network());
        usage(() -> session("--ttl", "60").network());
        usage(() -> session("--bbmd", "192.0.2.1", "--ttl", "0").network());
        usage(() -> session("--bbmd", "192.0.2.1", "--ttl", "29").network());
        usage(() -> session("--bind", "example.com").network());
        usage(() -> session("--site", "missing").network());
        usage(() -> session("--sc-profile", dir.resolve("none.yaml").toString()).network());
        usage(() -> session("--sc-profile", dir.toString()).network());
    }

    private static void usage(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(CliException.class,
                e -> assertThat(e.exitCode()).isEqualTo(ExitCode.USAGE));
    }

    @Test
    void theReadOnlyLockHasThreeSources() throws Exception {
        assertThat(session("--read-only").readOnlyReason()).contains("--read-only is given");
        env.put("BACNET_READ_ONLY", "true");
        assertThat(session().readOnlyReason()).hasValueSatisfying(r -> assertThat(r).contains("BACNET_READ_ONLY"));
        env.put("BACNET_READ_ONLY", "0");
        assertThat(session().readOnlyReason()).isEmpty();
        profile("locked", "read-only: true\ndefault-priority: 12\n");
        assertThat(session("--site", "locked").readOnlyReason()).hasValueSatisfying(
                r -> assertThat(r).contains("only an edit of the profile file"));
        assertThat(session("--site", "locked").defaultPriority()).hasValue(12);
    }

    @Test
    void aBacnetScFileGivesTheSecureConnectSettings() throws Exception {
        TestPki pki = TestPki.shared();
        TestPki.Identity id = pki.valid("cli");
        Path sc = dir.resolve("sc.yaml");
        Files.writeString(sc, """
                hubs: [wss://192.0.2.1:4443, wss://192.0.2.2:4443]
                certificate: %s
                key: { file: %s }
                ca: [%s]
                """.formatted(id.cert(), id.key(), pki.ca()));
        assertThatThrownBy(() -> session("--sc-profile", sc.toString()).network())
                .hasMessageContaining("device-uuid");
        Files.writeString(sc, Files.readString(sc) + "device-uuid: " + UUID.randomUUID() + "\n");
        NetworkSettings s = session("--sc-profile", sc.toString()).network();
        assertThat(s.secureConnect().orElseThrow().failoverHub()).isNotNull();
        Files.writeString(sc, Files.readString(sc).replace("wss://192.0.2.1:4443", "ws://192.0.2.1"));
        usage(() -> session("--sc-profile", sc.toString()).network());
    }

    @Test
    void theOperationTimeoutGrowsWithTheRetries() {
        assertThat(session("--timeout", "1s", "--retries", "1").operationTimeout()).isEqualTo(Duration.ofSeconds(14));
        assertThat(session().id()).hasSize(36);
    }
}
