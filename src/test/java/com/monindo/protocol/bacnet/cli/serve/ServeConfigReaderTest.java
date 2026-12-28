package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.cli.sim.Generator;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The configuration file of {@code serve}: every rule, with the place of the error. */
class ServeConfigReaderTest {

    @TempDir
    Path dir;

    private ServeConfig parse(String yaml) {
        return ServeConfigReader.parse(yaml, dir.resolve("serve.yaml"));
    }

    /** One device with these object lines (indented by four spaces under objects). */
    private static String device(String objects) {
        return "device:\n  instance: 7\n  name: Plant\nobjects:\n" + objects;
    }

    private static String object(String lines) {
        return "  - " + lines.strip().replace("\n", "\n    ") + "\n";
    }

    private void refused(String yaml, String message) {
        assertThatThrownBy(() -> parse(yaml)).isInstanceOf(CliException.class)
                .satisfies(e -> assertThat(((CliException) e).exitCode()).isEqualTo(ExitCode.USAGE))
                .hasMessageContaining(message);
    }

    @Test
    void aFullFileGivesTheModel() throws Exception {
        Files.createDirectories(dir.resolve("state"));
        ServeConfig c = parse("""
                device:
                  instance: 260001
                  name: Boiler room
                  vendor-id: 998
                  description: Test
                  location: Basement
                objects:
                  - id: analog-input,1
                    name: Supply
                    units: degrees-celsius
                    cov-increment: 0.5
                    min: -10
                    max: 90
                    source:
                      exec: [./temp.sh, --probe, "1"]
                      every: 30s
                      timeout: 3s
                      scale: 0.1
                      offset: -2
                  - id: ai:2
                    name: Level
                    units: 98
                    source: {file: level.txt, parse: json}
                  - id: analog-input,3
                    name: Weather
                    source:
                      http: https://example.com/w.json
                      json-pointer: /current/temperature
                  - id: analog-input,4
                    name: Ramp
                    source: {generator: sine, every: 2s, seed: 9}
                  - id: binary-input,1
                    name: Door
                    active-text: Open
                    inactive-text: Closed
                    source: {stdin: true}
                  - id: binary-output,1
                    name: Pump
                    writable: true
                    priorities: [8, 16]
                    value: inactive
                    on-write: {exec: [pump], timeout: 5s, on-failure: keep}
                  - id: multi-state-value,1
                    name: Mode
                    states: [Off, Heat, Cool]
                    source: {static: Cool}
                  - id: multi-state-output,1
                    name: Speed
                    states: [Low, High]
                    writable: true
                    value: "2"
                  - id: trend-log,1
                    name: Supply log
                    log: {object: "analog-input,1", every: 5m, buffer: 500}
                writes:
                  allow-from: [192.0.2.10, 192.0.2.10, "2001:db8::1"]
                state-dir: state
                limits: {scripts: 8, output-bytes: 4096, stdin-lines-per-second: 10, http-bytes: 2048}
                network: {bind: 127.0.0.1, port: 47900}
                """);
        assertThat(c.gateway()).isEmpty();
        assertThat(c.allowFrom()).containsExactly(InetAddress.getByName("192.0.2.10"),
                InetAddress.getByName("2001:db8::1"));
        assertThat(c.stateDir()).contains(dir.resolve("state"));
        assertThat(c.bounds()).isEqualTo(new ServeConfig.Bounds(8, 4096, 10, 2048));
        assertThat(c.network()).isPresent();
        ServeConfig.Device d = c.devices().get(0);
        assertThat(d.vendorId()).isEqualTo(998);
        assertThat(d.location()).contains("Basement");
        Point supply = d.objects().get(0);
        assertThat(supply.units()).hasValue(62);
        assertThat(supply.min()).contains(-10f);
        ServeConfig.Exec exec = (ServeConfig.Exec) supply.source().orElseThrow();
        assertThat(exec.argv()).containsExactly(dir.resolve("temp.sh").toString(), "--probe", "1");
        assertThat(exec.every()).isEqualTo(Duration.ofSeconds(30));
        assertThat(exec.scale()).isEqualTo(0.1);
        assertThat(exec.offset()).isEqualTo(-2);
        assertThat(((ServeConfig.FileRead) d.objects().get(1).source().orElseThrow()).path())
                .isEqualTo(dir.resolve("level.txt"));
        ServeConfig.Http http = (ServeConfig.Http) d.objects().get(2).source().orElseThrow();
        assertThat(http.parse()).isEqualTo(ServeConfig.Parse.JSON);
        assertThat(http.pointer()).contains("/current/temperature");
        assertThat(d.objects().get(3).source().orElseThrow()).isEqualTo(new ServeConfig.Gen(Generator.SINE,
                Duration.ofSeconds(2), 9));
        Point pump = d.objects().get(5);
        assertThat(pump.priorities()).isEqualTo(Set.of(8, 16));
        assertThat(pump.value()).contains(new BACnetValue.Enumerated(0));
        assertThat(pump.onWrite().orElseThrow().argv()).containsExactly("pump");
        assertThat(pump.onWrite().orElseThrow().keep()).isTrue();
        assertThat(d.objects().get(6).source().orElseThrow()).isEqualTo(new ServeConfig.Static(
                new BACnetValue.Unsigned(3)));
        assertThat(d.objects().get(7).value()).contains(new BACnetValue.Unsigned(2));
        assertThat(d.objects().get(8).log().orElseThrow().buffer()).isEqualTo(500);
        assertThat(d.object(new ObjectIdentifier(ObjectType.TREND_LOG, 1))).isPresent();
        assertThat(c.device(260001)).isPresent();
        assertThat(c.device(1)).isEmpty();
        assertThat(ServedObjects.build(d)).hasSize(9);
    }

    @Test
    void aGatewayTakesSeveralDevices() {
        ServeConfig c = parse("""
                gateway: {instance: 100, network: 1, virtual-network: 2}
                devices:
                  - device: {instance: 101, name: A}
                    objects:
                      - {id: "analog-value,1", name: X}
                  - device: {instance: 102, name: B}
                    objects:
                      - {id: "analog-value,1", name: X}
                """);
        assertThat(c.gateway().orElseThrow().name()).isEqualTo("Gateway");
        assertThat(c.devices()).extracting(ServeConfig.Device::instance).containsExactly(101, 102);
    }

    @Test
    void theDefaultsAreSafe() {
        ServeConfig c = parse(device(object("id: binary-value,1\nname: B\nwritable: true")));
        assertThat(c.allowFrom()).as("no address: every write is refused").isEmpty();
        assertThat(c.allowSecureConnect()).as("every write over BACnet/SC is refused").isFalse();
        assertThat(c.bounds()).isEqualTo(ServeConfig.Bounds.DEFAULT);
        Point p = c.devices().get(0).objects().get(0);
        assertThat(p.priorities()).isEmpty();
        assertThat(p.onWrite()).isEmpty();
        ServeConfig e = parse(device(object("id: analog-input,1\nname: A\nsource: {exec: [run]}")));
        ServeConfig.Exec exec = (ServeConfig.Exec) e.devices().get(0).objects().get(0).source().orElseThrow();
        assertThat(exec.every()).isEqualTo(Duration.ofSeconds(10));
        assertThat(exec.timeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(exec.argv()).as("a program without a slash is found on PATH").containsExactly("run");
        ServeConfig b = parse(device(object("id: binary-input,1\nname: B\nsource: {exec: [run]}")
                + object("id: multi-state-input,1\nname: M\nstates: [a, b]\nsource: {exec: [run]}")));
        assertThat(((ServeConfig.Exec) b.devices().get(0).objects().get(0).source().orElseThrow()).parse())
                .isEqualTo(ServeConfig.Parse.BOOLEAN);
        assertThat(((ServeConfig.Exec) b.devices().get(0).objects().get(1).source().orElseThrow()).parse())
                .isEqualTo(ServeConfig.Parse.STATE);
    }

    /** One case per line: the lines of the object, {@code |}, a part of the message. */
    private static final String CASES = """
            id: analog-input,1\\nname: A\\nwritable: true | only an output or a value can be writable
            id: analog-output,1\\nname: A\\nsource: {static: 1} | a source gives the value of an input
            id: analog-value,1\\nname: A\\nwritable: true\\nsource: {static: 1} | a source gives the value
            id: analog-value,1\\nname: A\\npriorities: [8] | 'priorities' needs 'writable: true'
            id: analog-value,1\\nname: A\\nwritable: true\\npriorities: [17] | priorities: expected an integer from 1 to 16
            id: analog-value,1\\nname: A\\non-write: {exec: [x]} | 'on-write' needs 'writable: true'
            id: analog-value,1\\nname: A\\nwritable: true\\non-write: {exec: [x], on-failure: retry} | expected revert or keep
            id: analog-value,1\\nname: A\\nwritable: true\\non-write: {exec: [x], timeout: 2m} | timeout: expected a duration
            id: analog-value,1\\nname: A\\nwritable: true\\non-write: {exec: []} | a shell is never used
            id: analog-value,1\\nname: A\\nwritable: true\\non-write: {exec: [" "]} | the program is empty
            id: analog-value,1\\nname: A\\nwritable: true\\non-write: {exec: [x], shell: true} | shell
            id: analog-input,1\\nname: A\\nsource: {static: 1, exec: [x]} | give exactly one of
            id: analog-input,1\\nname: A\\nsource: {} | give exactly one of
            id: analog-input,1\\nname: A\\nsource: {exec: [x], every: 500ms} | every: expected a duration from 1s
            id: analog-input,1\\nname: A\\nsource: {exec: [x], every: 2d} | every: expected a duration
            id: analog-input,1\\nname: A\\nsource: {exec: [x], parse: xml} | expected number, boolean, state or json
            id: analog-input,1\\nname: A\\nsource: {exec: [x], scale: big} | scale: expected a number
            id: analog-input,1\\nname: A\\nsource: {exec: [x], offset: .nan} | offset: expected a number
            id: analog-input,1\\nname: A\\nsource: {exec: [x], seed: 1} | seed
            id: analog-input,1\\nname: A\\nsource: {stdin: false} | give 'stdin: true'
            id: analog-input,1\\nname: A\\nsource: {generator: noise} | expected ramp, walk, sine or square
            id: analog-input,1\\nname: A\\nsource: {generator: ramp, seed: -1} | seed: expected an integer
            id: analog-value,1\\nname: A\\nsource: {generator: ramp} | only an analog input takes a generator
            id: analog-input,1\\nname: A\\nsource: {http: ftp://example.com/x} | give an http:// or https:// address
            id: analog-input,1\\nname: A\\nsource: {http: "https://user:pw@example.com/"} | no user name
            id: analog-input,1\\nname: A\\nsource: {http: "https://example.com/#x"} | no fragment
            id: analog-input,1\\nname: A\\nsource: {http: "https://exa mple.com/"} | not a valid address
            id: analog-input,1\\nname: A\\nsource: {http: "https:///x"} | with a host
            id: analog-input,1\\nname: A\\nsource: {http: "https://example.com/", json-pointer: a/b} | json-pointer
            id: analog-input,1\\nname: A\\nsource: {http: "https://example.com/", json-pointer: /a~2} | json-pointer
            id: analog-input,1\\nname: A\\nunits: furlongs | is not a unit
            id: analog-input,1\\nname: A\\nunits: 70000 | is not a unit
            id: analog-input,1\\nname: A\\ncov-increment: -1 | cov-increment: expected a number
            id: analog-input,1\\nname: A\\nmin: 5 | give 'min' and 'max' together
            id: analog-input,1\\nname: A\\nmin: 5\\nmax: 1 | with min at most max
            id: analog-input,1\\nname: A\\nmin: 1e39\\nmax: 1e40 | min: expected a number
            id: analog-input,1\\nname: A\\nvalue: warm | is not a value of this object: give a number
            id: binary-value,1\\nname: B\\nvalue: maybe | give active or inactive
            id: binary-value,1\\nname: B\\nunits: percent | 'units' does not apply
            id: binary-value,1\\nname: B\\nactive-text: On | give 'active-text' and 'inactive-text' together
            id: multi-state-value,1\\nname: M | needs 'states'
            id: multi-state-value,1\\nname: M\\nstates: [a]\\nvalue: 2 | give a state number from 1 to 1
            id: analog-value,1\\nname: A\\nstates: [a] | 'states' does not apply
            id: analog-value,1\\nname: A\\nvalue: 1\\nsource: {static: 2} | give 'value' or a static source
            id: trend-log,1\\nname: T | a Trend Log needs 'log'
            id: analog-value,1\\nname: A\\nlog: {object: "analog-value,1"} | only a Trend Log or an Event Log takes 'log'
            id: trend-log,1\\nname: T\\nvalue: 1 | 'value' does not apply
            id: trend-log,1\\nname: T\\nwritable: true | only an output or a value can be writable
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,9"} | is not an input, output or value of device 7
            id: trend-log,1\\nname: T\\nlog: {object: "trend-log,1"} | is not an input, output or value
            id: trend-log,1\\nname: T\\nlog: {object: nothing} | log.object
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,1", every: 1015ms} | log.every: a multiple of 10 ms
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,1", buffer: 0} | buffer: expected an integer
            id: trend-log,1\\nname: T\\nlog: {every: 1m} | the key 'object' is missing
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,1", on-change: true, every: 1m} | not both
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,1", on-change: false} | give true, or the smallest
            id: trend-log,1\\nname: T\\nlog: {object: "analog-value,1", on-change: -1} | log.on-change: expected a number
            id: trend-log-multiple,1\\nname: T | needs 'log'
            id: trend-log-multiple,1\\nname: T\\nlog: {objects: []} | give 'objects', 1 to 32
            id: trend-log-multiple,1\\nname: T\\nlog: {objects: ["analog-value,9"]} | log.objects: analog-value,9 is not an
            id: trend-log-multiple,1\\nname: T\\nlog: {objects: ["av:1", "analog-value,1"]} | is given twice
            id: trend-log-multiple,1\\nname: T\\nlog: {objects: ["analog-value,1"], on-change: true} | records at an interval
            id: loop,1\\nname: L | serve publishes analog, binary and multi-state
            id: schedule,1\\nname: S | a Schedule object needs 'schedule'
            id: nothing\\nname: S | id:
            name: S | the key 'id' is missing
            id: analog-value,1 | the key 'name' is missing
            id: analog-value,1\\nname: A\\ncolour: red | colour
            """;

    static Stream<Arguments> cases() {
        return CASES.lines().map(l -> {
            int bar = l.lastIndexOf(" | ");
            return Arguments.of(l.substring(0, bar).replace("\\n", "\n"), l.substring(bar + 3));
        });
    }

    @ParameterizedTest
    @MethodSource("cases")
    void anObjectThatBreaksARuleIsRefusedAtItsPlace(String lines, String message) {
        String objects = object("id: analog-value,1\nname: Logged") + object(lines);
        refused(device(objects), message.strip());
        refused(device(objects), "serve.yaml:");
    }

    @Test
    void theFileAsAWholeIsChecked() throws Exception {
        String one = object("id: analog-value,1\nname: A");
        refused("objects:\n" + one, "the key 'device' is missing");
        refused(device(""), "'objects' is empty");
        refused(device(one + one), "is given twice");
        refused(device(one + object("id: analog-value,2\nname: A")), "the name 'A' is given twice");
        refused(device(one) + "devices: []\n", "'devices' needs a 'gateway' section");
        refused(device(one) + "writes: {allow-from: [example.com]}\n", "is not an IP address");
        refused(device(one) + "writes: {allow-from: [192.0.2.1], deny-from: []}\n", "deny-from");
        refused(device(one) + "state-dir: none\n", "is not a directory");
        refused(device(one) + "limits: {scripts: 65}\n", "scripts");
        refused(device(one) + "limits: {output-bytes: 10}\n", "output-bytes");
        refused(device(one) + "mystery: 1\n", "mystery");
        refused("device: {instance: 4194303, name: X}\nobjects:\n" + one, "instance");
        refused("device: {instance: 1}\nobjects:\n" + one, "the key 'name' is missing");
        refused("device: {name: X}\nobjects:\n" + one, "the key 'instance' is missing");
        StringBuilder many = new StringBuilder("writes:\n  allow-from:\n");
        for (int i = 1; i <= 33; i++) {
            many.append("    - 192.0.2.").append(i).append('\n');
        }
        refused(device(one) + many, "at most 32 addresses");
        refused("gateway: {instance: 1, network: 1, virtual-network: 1}\ndevices: []\n", "must differ");
        refused("gateway: {instance: 1, network: 1, virtual-network: 2}\ndevices: []\n", "'devices' is empty");
        refused("gateway: {instance: 1, network: 1}\ndevices: []\n", "'virtual-network' is missing");
        refused("gateway: {instance: 1, network: 1, virtual-network: 2}\n" + device(one), "under 'devices'");
        refused("gateway: {instance: 1, network: 1, virtual-network: 2}\ndevices:\n  - objects:\n    " + one.strip()
                + "\n", "the key 'device' is missing");
        refused("gateway: {instance: 1, network: 1, virtual-network: 2}\ndevices:\n"
                + "  - device: {instance: 1, name: X}\n    objects:\n      - {id: \"analog-value,1\", name: A}\n",
                "is given twice, or is the gateway");
        refused("device: [1]\n", "serve.yaml");
        refused(": :\n", "not valid YAML");
    }

    @Test
    void anIdentifierSplitInAFlowMapGetsAHint() {
        refused(device(object("id: analog-value,1\nname: A") + object("id: trend-log,1\nname: T\n"
                + "log: { object: analog-value,1, every: 60s }")), "put the identifier in quotes");
        ServeConfig c = parse(device(object("id: analog-value,1\nname: A") + object("id: trend-log,1\nname: T\n"
                + "log: { object: av:1, every: 60s }")));
        assertThat(c.devices().get(0).objects().get(1).log().orElseThrow().objects())
                .containsExactly(new ObjectIdentifier(ObjectType.ANALOG_VALUE, 1));
        refused("device: {instance: 1, name: X}\nobjects:\n  - {id: analog-value,1, name: A}\n",
                "put the identifier in quotes");
    }

    @Test
    void aMissingFileIsAUsageError() throws Exception {
        assertThatThrownBy(() -> ServeConfigReader.read(dir.resolve("none.yaml"))).isInstanceOf(CliException.class)
                .hasMessageContaining("no file");
        Path file = dir.resolve("serve.yaml");
        Files.writeString(file, device(object("id: analog-value,1\nname: A")));
        assertThat(ServeConfigReader.read(file).devices()).hasSize(1);
        assertThatThrownBy(() -> ServeConfigReader.read(dir)).isInstanceOf(CliException.class)
                .hasMessageContaining("cannot be read");
    }

    @Test
    void theServerChecksTheObjectsToo() {
        refused(device(object("id: analog-input,1\nname: " + "n".repeat(257))), "analog-input,1: name longer than 256");
        refused(device(object("id: analog-input,1\nname: A\nmin: 0\nmax: 10\nvalue: 20")), "is not from min to max");
        refused(device(object("id: multi-state-value,1\nname: M\nstates: [a, a]")), "give each text once");
        StringBuilder states = new StringBuilder();
        for (int i = 0; i < 1025; i++) {
            states.append(i == 0 ? "" : ", ").append('s').append(i);
        }
        refused(device(object("id: multi-state-value,1\nname: M\nstates: [" + states + "]")),
                "number of states out of range");
    }

    @Test
    void sameIgnoresThePlaceInTheFile() {
        Point a = parse(device(object("id: analog-value,1\nname: A"))).devices().get(0).objects().get(0);
        Point b = parse(device("\n\n" + object("id: analog-value,1\nname: A"))).devices().get(0).objects().get(0);
        Point c = parse(device(object("id: analog-value,1\nname: B"))).devices().get(0).objects().get(0);
        assertThat(a.where()).isNotEqualTo(b.where());
        assertThat(Serve.same(a, b)).isTrue();
        assertThat(Serve.same(a, c)).isFalse();
    }
}
