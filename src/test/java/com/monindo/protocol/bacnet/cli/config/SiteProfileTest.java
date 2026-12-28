package com.monindo.protocol.bacnet.cli.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.CliException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SiteProfileTest {

    private static final String FULL = """
            network:
              bind: 192.0.2.10
              port: 47809
              broadcast: 192.0.2.255
            foreign-device:
              bbmd: 192.0.2.1:47808
              ttl: 600
            aliases:
              devices:
                boiler: "1001"
                ahu: 192.0.2.30
              points:
                supply:
                  device: boiler
                  object: ai:1
            read-only: false
            default-priority: 8
            timeouts:
              apdu: 2s
              retries: 3
            passwords:
              reinit: { env: BACNET_REINIT_PASSWORD }
              backup: { prompt: true }
            mcp:
              writable:
                - device: boiler
                  object: ao:1
                  priorities: [8]
            """;

    @Test
    void readsEverySection() {
        SiteProfile p = SiteProfile.parse("plant", FULL, "plant.yaml");
        assertThat(p.name()).isEqualTo("plant");
        assertThat(p.network().orElseThrow().bind()).contains("192.0.2.10");
        assertThat(p.network().orElseThrow().port()).hasValue(47809);
        assertThat(p.foreignDevice().orElseThrow().ttl()).isEqualTo(600);
        assertThat(p.deviceAliases()).containsEntry("boiler", "1001").containsEntry("ahu", "192.0.2.30");
        assertThat(p.pointAliases().get("supply")).isEqualTo(new SiteProfile.Point("boiler", "ai:1"));
        assertThat(p.readOnly()).isFalse();
        assertThat(p.defaultPriority()).hasValue(8);
        assertThat(p.timeout()).contains(Duration.ofSeconds(2));
        assertThat(p.retries()).hasValue(3);
        assertThat(p.secureConnect()).isEmpty();
    }

    @Test
    void readsTheSecureConnectSection() {
        UUID uuid = UUID.randomUUID();
        String text = """
                secure-connect:
                  hubs: [wss://hub.example.com:4443, wss://hub2.example.com:4443]
                  certificate: device.pem
                  key: { file: device.key }
                  ca: [ca.pem]
                  device-uuid: %s
                """.formatted(uuid);
        SiteProfile.ScSettings sc = SiteProfile.parse("sc", text, "sc.yaml").secureConnect().orElseThrow();
        assertThat(sc.hubs()).hasSize(2);
        assertThat(sc.key()).isEqualTo("device.key");
        assertThat(sc.deviceUuid()).contains(uuid);
        SiteProfile.ScSettings alone = SiteProfile.parseSecureConnect("""
                hubs: wss://hub.example.com:4443
                certificate: device.pem
                key: { file: device.key }
                ca: ca.pem
                """, "sc.yaml");
        assertThat(alone.ca()).containsExactly("ca.pem");
        assertThat(alone.deviceUuid()).isEmpty();
    }

    @Test
    void refusesWhatIsNotValid() {
        bad("unknown: 1\n", "unknown key 'unknown'");
        bad("network:\n  bind: 192.0.2.1\n  speed: 10\n", "unknown key 'speed'");
        bad("default-priority: 17\n", "default-priority");
        bad("read-only: yes\n", "expected true or false");
        bad("timeouts:\n  apdu: 2 minutes\n", "timeouts.apdu");
        bad("timeouts:\n  retries: 11\n", "retries");
        bad("foreign-device:\n  ttl: 30\n", "'bbmd' is missing");
        bad("foreign-device:\n  bbmd: 192.0.2.1\n  ttl: 29\n", "ttl");
        bad("aliases:\n  devices:\n    a: \n", "empty");
        bad("aliases:\n  points:\n    a:\n      device: x\n", "'object' is missing");
        bad("aliases:\n  others: {}\n", "unknown key 'others'");
        bad("passwords:\n  reinit: { file: a, env: B }\n", "");
        bad("secure-connect:\n  certificate: a.pem\n  key: { file: k }\n", "hubs");
        bad("secure-connect:\n  hubs: [a]\n  key: { file: k }\n", "'certificate' is missing");
        bad("secure-connect:\n  hubs: [a]\n  certificate: c\n", "'key' is missing");
        bad("secure-connect:\n  hubs: [a]\n  certificate: c\n  key: { env: KEY }\n", "from a file");
        bad("secure-connect:\n  hubs: [a]\n  certificate: c\n  key: { file: k }\n  device-uuid: x\n", "UUID");
        bad("mcp:\n  writable:\n    - device: a\n      object: av:1\n      priorities: [8]\n      color: red\n",
                "unknown key 'color'");
        bad("mcp:\n  writable:\n    - device: a\n      priorities: [8]\n", "the key 'object' is missing");
        bad("mcp:\n  writable:\n    - { device: a, object: av:1, priorities: [8, 8] }\n", "given twice");
        bad("mcp:\n  writable:\n    - { device: a, object: av:1, priorities: [x] }\n", "from 1 to 16");
        bad("mcp:\n  writable:\n    - { device: a, object: av:1, priorities: }\n", "'priorities' lists 1 to 16");
        assertThat(SiteProfile.parse("p", "mcp:\n  writable:\n    - { device: a, object: av:1 }\n", "p.yaml")
                .agentWrites().get(0).priorities()).isEmpty();
        bad("- a\n- b\n", "");
        bad("network: !!binary aGVsbG8=\n", "tags are not allowed");
    }

    private static void bad(String text, String message) {
        assertThatThrownBy(() -> SiteProfile.parse("x", text, "x.yaml"))
                .isInstanceOf(CliException.class).hasMessageContaining("x.yaml").hasMessageContaining(message);
    }

    @Test
    void theNameOfAProfileIsRestricted() {
        assertThat(SiteProfile.NAME.matcher("plant-1.a_b").matches()).isTrue();
        assertThat(SiteProfile.NAME.matcher("../etc").matches()).isFalse();
        assertThat(SiteProfile.NAME.matcher(".hidden").matches()).isFalse();
        assertThat(Optional.of("x".repeat(65)).filter(n -> SiteProfile.NAME.matcher(n).matches())).isEmpty();
    }
}
