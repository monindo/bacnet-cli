package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.sctest.TestPki;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DoctorCommandTest {

    @TempDir
    Path dir;

    private static Map<String, String> statuses(CliRun r) throws Exception {
        List<?> checks = (List<?>) JsonReader.readObject(r.out()).get("checks");
        return checks.stream().map(c -> (Map<?, ?>) c).collect(Collectors.toMap(c -> (String) c.get("check"),
                c -> (String) c.get("status"), (a, b) -> a + "," + b));
    }

    @Test
    void aWorkingSitePassesEveryCheck() throws Exception {
        try (TestSite site = new TestSite(dir)) {
            CliRun r = site.run("doctor", "--wait", "1s");
            assertThat(r.code()).as(r.err()).isZero();
            assertThat(statuses(r)).containsEntry("settings", "ok").containsEntry("socket", "ok")
                    .containsEntry("discovery", "ok").containsEntry("own broadcast", "skip")
                    .containsEntry("audit trail", "ok");
            r = site.onTerminal("doctor", "--wait", "1s");
            assertThat(r.out()).contains("STATUS", "discovery", "1 device answered");
            site.server().close();
        }
    }

    @Test
    void noAnswerIsAFailedCheckWithItsFix() throws Exception {
        try (TestSite site = TestSite.empty(dir)) {
            site.env("BACNET_STATE_DIR", Files.writeString(dir.resolve("file"), "x").resolve("state").toString());
            CliRun r = site.run("doctor", "--wait", "1s");
            assertThat(r.code()).isEqualTo(6);
            assertThat(statuses(r)).containsEntry("audit trail", "fail");
            assertThat(r.out()).contains("--broadcast");
            assertThat(site.run("doctor", "--wait", "0s").code()).isEqualTo(2);
        }
    }

    @Test
    void theCertificatesOfBacnetScAreChecked() throws Exception {
        TestPki pki = TestPki.shared();
        TestPki.Identity expired = pki.expired();
        Path junk = Files.writeString(dir.resolve("junk.pem"), "not a certificate");
        Path sc = dir.resolve("sc.yaml");
        Files.writeString(sc, """
                hubs: [wss://192.0.2.1:4443]
                certificate: %s
                key: { file: %s }
                ca: [%s, %s]
                device-uuid: %s
                """.formatted(expired.cert(), dir.resolve("no-key.pem"), pki.ca(), junk, UUID.randomUUID()));
        try (TestSite site = new TestSite(dir.resolve("site"))) {
            CliRun r = site.run("--sc-profile", sc.toString(), "doctor", "--wait", "1s");
            assertThat(r.code()).isEqualTo(6);
            Map<String, String> s = statuses(r);
            assertThat(s).containsEntry("certificate " + expired.cert().getFileName(), "fail")
                    .containsEntry("certificate " + pki.ca().getFileName(), "ok")
                    .containsEntry("certificate junk.pem", "fail").containsEntry("private key", "fail");
        }
    }

    @Test
    void withoutAnInterfaceTheSettingsFail() throws Exception {
        StringWriter out = new StringWriter();
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.resolve("c").toString(), "BACNET_STATE_DIR",
                dir.resolve("s").toString()), dir, "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        int code = Main.run(new String[] {"doctor"}, new PrintWriter(out, true), new PrintWriter(new StringWriter()),
                false, host);
        assertThat(code).isEqualTo(6);
        assertThat(statuses(new CliRun(code, out.toString(), ""))).containsEntry("settings", "ok")
                .containsEntry("socket", "fail");
        assertThat(out.toString()).contains("--bind");
    }

    @Test
    void anIpv6AddressIsBacnetIpv6WithItsMulticastGroup() throws Exception {
        StringWriter out = new StringWriter();
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.resolve("c").toString(), "BACNET_STATE_DIR",
                dir.resolve("s").toString()), dir, "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        int code = Main.run(new String[] {"--bind", "::1", "--port", "0", "--timeout", "200ms", "--retries", "0",
                "doctor", "--wait", "1s"}, new PrintWriter(out, true), new PrintWriter(new StringWriter()), false,
                host);
        List<?> checks = (List<?>) JsonReader.readObject(out.toString()).get("checks");
        Map<?, ?> settings = (Map<?, ?>) checks.get(0);
        assertThat(code).as(out.toString()).isIn(0, 6);
        assertThat((String) settings.get("detail")).contains("BACnet/IPv6 on 0:0:0:0:0:0:0:1 port 0")
                .contains("multicast group ff02::bac0 (the default)").doesNotContain("broadcast");
        checks.stream().map(c -> (Map<?, ?>) c).filter(c -> "discovery".equals(c.get("check"))
                && "fail".equals(c.get("status"))).forEach(c -> assertThat((String) c.get("fix"))
                .contains("network.multicast").doesNotContain("--broadcast"));
    }

    @Test
    void aForeignDeviceWithoutItsBbmdFails() throws Exception {
        StringWriter out = new StringWriter();
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.resolve("c").toString(), "BACNET_STATE_DIR",
                dir.resolve("s").toString()), dir, "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        int code = Main.run(new String[] {"--bind", "127.0.0.1", "--port", "0", "--bbmd", "127.0.0.1:9",
                "--timeout", "200ms", "--retries", "0", "doctor", "--wait", "1s"}, new PrintWriter(out, true),
                new PrintWriter(new StringWriter()), false, host);
        assertThat(code).isEqualTo(6);
        Map<String, String> s = statuses(new CliRun(code, out.toString(), ""));
        assertThat(s).containsEntry("socket", "ok").containsEntry("foreign device", "fail");
    }
}
