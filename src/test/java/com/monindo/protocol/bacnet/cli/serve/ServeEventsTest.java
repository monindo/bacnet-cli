package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The alarms of {@code serve}: classes, alarms, enrollments, logs, forwarders and alerts, and who may change them. */
class ServeEventsTest {

    private static final String CLASS = "  - {id: \"notification-class,1\", name: Class}\n";

    @TempDir
    Path dir;
    private int servePort;
    private int listenPort;
    private final StringBuffer lines = new StringBuffer();

    @BeforeEach
    void ports() throws IOException {
        servePort = TestPorts.udp();
        listenPort = TestPorts.udp();
    }

    private Serve start(String yaml, InputStream stdin) throws HubAbsentException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        return Serve.start(config(yaml), Network.udp(), new NetworkSettings(Optional.of(loopback), servePort,
                Optional.of(loopback), OptionalInt.of(listenPort), Optional.empty(), Optional.empty(),
                Optional.empty(), Duration.ofSeconds(1), 0, false), Map.of(), stdin,
                line -> lines.append(line).append('\n'), false);
    }

    private ServeConfig config(String yaml) {
        return ServeConfigReader.parse(yaml, dir.resolve("serve.yaml"));
    }

    private CliRun cli(int port, String... args) {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port", String.valueOf(port),
                "--broadcast", "127.0.0.1:" + servePort, "--timeout", "2s", "--retries", "0", "--yes"));
        all.addAll(List.of(args));
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.resolve("config").toString(), "BACNET_STATE_DIR",
                dir.resolve("state" + port).toString()), dir.resolve("home"), "Linux", q -> Optional.empty(),
                Network.udp(), Clock.systemUTC());
        int code = Main.run(all.toArray(String[]::new), new PrintWriter(out, true), new PrintWriter(err, true), false,
                host);
        return new CliRun(code, out.toString(), err.toString());
    }

    private CliRun cli(String... args) throws IOException {
        return cli(TestPorts.udp(), args);
    }

    private String at() {
        return "127.0.0.1:" + servePort;
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < end && !condition.getAsBoolean()) {
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    /** Event_State as a client reads it. */
    private int state(ObjectType type, int instance) {
        String out = cli0("--output", "json", "read", at(), type.value() + "," + instance, "event-state");
        Matcher m = Pattern.compile("\"type\":\"enumerated\",\"value\":([0-9]+)").matcher(out);
        assertThat(m.find()).as(out + lines).isTrue();
        return Integer.parseInt(m.group(1));
    }

    @Test
    void anAlarmAnAlertAndAFaultReachTheRecipientAndTheLog() throws Exception {
        PipedOutputStream feed = new PipedOutputStream();
        try (Serve serve = start("""
                device: {instance: 260201, name: Plant}
                alarms: {acknowledge-from: [127.0.0.1]}
                objects:
                  - id: ai:1
                    name: Level
                    source: {stdin: true}
                    alarm: {class: 1, high: 80, low: 5, deadband: 2}
                  - id: nc:1
                    name: Critical
                    notify:
                      priorities: [40, 60, 200]
                      ack-required: [to-offnormal]
                      recipients: [{to: "127.0.0.1:%d", process-id: 7}]
                  - {id: el:1, name: Events, log: {buffer: 50}}
                  - {id: ae:1, name: Messages, alert: {class: 1}}
                """.formatted(listenPort), new PipedInputStream(feed))) {
            assertThat(state(ObjectType.ANALOG_INPUT, 1)).as("no alarm before the first value").isZero();
            CompletableFuture<CliRun> listen = CompletableFuture.supplyAsync(() -> cli(listenPort, "--output", "jsonl",
                    "listen", "--count", "3", "--duration", "20s"));
            Thread.sleep(1500); // the listener must have its socket: an unconfirmed notification comes once
            for (String line : List.of("{\"object\":\"ai:1\",\"value\":95}",
                    "{\"alert\":\"Messages\",\"type\":12,\"object\":\"ai:1\",\"values\":[3,\"filter\",true,-1,2.5]}",
                    "{\"object\":\"ai:1\",\"value\":95,\"reliability\":\"no-sensor\"}", "{\"alert\":\"ae:9\",\"type\":1}",
                    "{\"alert\":\"ae:1\"}", "{\"alert\":\"ae:1\",\"type\":1,\"values\":[null]}",
                    "{\"alert\":\"ae:1\",\"type\":1,\"object\":\"ai:7\"}", "{\"alert\":\"ae:1\",\"type\":1,\"value\":2}")) {
                feed.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                feed.flush();
                Thread.sleep(100);
            }
            CliRun heard = listen.get(30, TimeUnit.SECONDS);
            assertThat(heard.code()).as(heard.err()).isZero();
            assertThat(heard.out().lines().toList()).hasSize(3).satisfiesExactly(
                    l -> assertThat(l).contains("high-limit", "\"priority\":40", "\"processId\":7",
                            "\"ackRequired\":true"),
                    l -> assertThat(l).contains("alert-enrollment,1", "extended", "filter"),
                    l -> assertThat(l).contains("\"toState\":\"fault\"", "\"priority\":60"));
            assertThat(eventually(() -> lines.toString().contains("unknown key 'value'"))).as(lines.toString())
                    .isTrue();
            assertThat(lines.toString()).contains("1 alarms, 3 event objects",
                    "alarms: acknowledged from 127.0.0.1; recipients changed from nowhere",
                    "alert: device 260201, alert-enrollment,1: type 12", "'alert' is not an alert enrollment",
                    "give 'type'", "'values': give numbers", "'object' is not an object");
            CliRun log = cli("--output", "csv", "event-log", at(), "el:1");
            assertThat(log.out()).as(log.err()).contains("high-limit", "extended", "fault");
            CliRun ack = cli("ack", at(), "ai:1", "to-offnormal");
            assertThat(ack.code()).as(ack.err()).isZero();
            assertThat(serve.metrics()).contains("bacnet_server_event_notifications_sent_total");
        }
    }

    @Test
    void nobodyChangesTheRecipientsOrAcknowledgesByDefault() throws Exception {
        String yaml = """
                device: {instance: 260202, name: Plant}
                writes: {allow-from: [127.0.0.1]}
                objects:
                  - {id: ai:1, name: Level, value: 90, alarm: {class: 1, high: 80}}
                  - {id: nc:1, name: Critical, notify: {ack-required: [to-offnormal]}}
                  - {id: nf:1, name: Forwarder}
                """;
        try (Serve serve = start(yaml, InputStream.nullInputStream())) {
            assertThat(eventually(() -> state(ObjectType.ANALOG_INPUT, 1) == 3))
                    .isTrue();
            String[][] changes = {{"recipients", "add", at(), "nc:1", "192.0.2.10"},
                    {"recipients", "add", at(), "nf:1", "192.0.2.10"},
                    {"recipients", "subscribe", at(), "nf:1", "192.0.2.10"}, {"ack", at(), "ai:1", "to-offnormal"}};
            for (String[] c : changes) {
                assertThat(cli(c).code()).as(String.join(" ", c)).isEqualTo(4);
            }
            assertThat(serve.reload(config(yaml + "alarms: {recipients-secure-connect: true, "
                    + "acknowledge-secure-connect: true, recipients-from: [192.0.2.1]}\n"))).isEqualTo(
                    Serve.Reload.DONE);
            for (String[] c : changes) {
                assertThat(cli(c).code()).as(String.join(" ", c)).isEqualTo(4);
            }
            assertThat(serve.reload(config(yaml + "alarms: {recipients-from: [127.0.0.1], acknowledge-from: "
                    + "[127.0.0.1]}\n"))).isEqualTo(Serve.Reload.DONE);
            for (String[] c : changes) {
                CliRun r = cli(c);
                assertThat(r.code()).as(String.join(" ", c) + r.err()).isZero();
            }
            assertThat(cli("recipients", "show", at(), "nf:1").out()).contains("minutesRemaining", "192.0.2.10:47808");
            CliRun priority = cli("write", at(), "nc:1", "--property", "ack-required", "--json-value",
                    "{\"type\":\"bit-string\",\"value\":\"000\"}");
            assertThat(priority.code()).as("only the lists of the recipients").isEqualTo(4);
        }
        assertThat(lines.toString()).contains("alarms: acknowledged from 127.0.0.1; recipients changed from 127.0.0.1");
    }

    @Test
    void behindAGatewayTheAddressOfTheSenderDecides() throws Exception {
        String yaml = """
                gateway: {instance: 260210, name: Gateway, network: 1, virtual-network: 2602}
                alarms: {recipients-from: [%s]}
                devices:
                  - device: {instance: 260211, name: A}
                    objects:
                      - {id: nf:1, name: Forwarder}
                """;
        String[] subscribe = {"recipients", "subscribe", at(), "nf:1", "192.0.2.10", "--network", "2602", "--mac",
                "03F873"};
        try (Serve serve = start(yaml.formatted("192.0.2.1"), InputStream.nullInputStream())) {
            CliRun no = cli(subscribe);
            assertThat(no.code()).as(no.err()).isEqualTo(4);
            assertThat(serve.reload(config(yaml.formatted("127.0.0.1")))).isEqualTo(Serve.Reload.DONE);
            CliRun yes = cli(subscribe);
            assertThat(yes.code()).as(yes.err()).isZero();
        }
    }

    @Test
    void theFeedbackOfTheEquipmentMakesACommandFailure() throws Exception {
        PipedOutputStream feed = new PipedOutputStream();
        try (Serve serve = start("""
                device: {instance: 260203, name: Plant}
                objects:
                  - {id: bo:1, name: Pump, writable: true, alarm: {class: 1, feedback: bi:1}}
                  - {id: bi:1, name: Pump state, source: {stdin: true}}
                  - {id: ee:1, name: Pump watch, watch: {object: bo:1, class: 1, feedback: bi:1}}
                """ + CLASS, new PipedInputStream(feed))) {
            assertThat(state(ObjectType.BINARY_OUTPUT, 1)).isZero();
            feed.write("{\"object\":\"bi:1\",\"value\":true}\n".getBytes(StandardCharsets.UTF_8));
            feed.flush();
            assertThat(eventually(() -> state(ObjectType.BINARY_OUTPUT, 1) == 2)).isTrue();
            assertThat(eventually(() -> state(ObjectType.EVENT_ENROLLMENT, 1) == 2)).isTrue();
            feed.write("{\"object\":\"bi:1\",\"value\":false}\n".getBytes(StandardCharsets.UTF_8));
            feed.flush();
            assertThat(eventually(() -> state(ObjectType.BINARY_OUTPUT, 1) == 0)).isTrue();
        }
    }

    @Test
    void eachConditionOfAnEnrollmentWorks() throws Exception {
        PipedOutputStream feed = new PipedOutputStream();
        String yaml = """
                device: {instance: 260204, name: Plant}
                objects:
                  - {id: ee:1, name: Limit, watch: {object: ai:1, class: 1, high: 50}}
                  - {id: ee:2, name: Distance, watch: {object: ai:1, class: 1, high: 10, low: 10, setpoint: av:1}}
                  - {id: ee:3, name: State, watch: {object: mi:1, class: 1, states: [Jam]}}
                  - {id: ee:4, name: Flag, watch: {object: ai:1, class: 1, flags: [fault]}}
                  - {id: ee:5, name: Moved, watch: {object: ai:1, class: 1, change: 5, type: event}}
                  - {id: ee:6, name: Log full, watch: {object: el:1, class: 1, records: 3, type: event}}
                  - {id: ai:1, name: Level, value: 20, source: {stdin: true}}
                  - {id: av:1, name: Setpoint, value: 20}
                  - {id: mi:1, name: Mode, states: [Run, Jam], source: {stdin: true}}
                  - {id: el:1, name: Events}
                  - {id: el:2, name: More events}
                """ + CLASS;
        try (Serve serve = start(yaml, new PipedInputStream(feed))) {
            for (int i = 1; i <= 6; i++) {
                assertThat(state(ObjectType.EVENT_ENROLLMENT, i)).as("ee:" + i).isZero();
            }
            feed.write(("{\"object\":\"ai:1\",\"value\":60,\"reliability\":\"over-range\"}\n"
                    + "{\"object\":\"mi:1\",\"value\":\"Jam\"}\n").getBytes(StandardCharsets.UTF_8));
            feed.flush();
            assertThat(eventually(() -> state(ObjectType.EVENT_ENROLLMENT, 3) == 2)).isTrue();
            assertThat(eventually(() -> state(ObjectType.EVENT_ENROLLMENT, 4) != 0)).isTrue();
            feed.write("{\"object\":\"ai:1\",\"value\":60}\n".getBytes(StandardCharsets.UTF_8));
            feed.flush();
            assertThat(eventually(() -> state(ObjectType.EVENT_ENROLLMENT, 1) == 3)).isTrue();
            assertThat(eventually(() -> state(ObjectType.EVENT_ENROLLMENT, 2) == 3)).isTrue();
            // a log does not record that it filled up itself: another log does
            assertThat(eventually(() -> cli0("event-log", at(), "el:2").contains("buffer-ready"))).isTrue();
            feed.write("{\"object\":\"ai:1\",\"value\":70}\n".getBytes(StandardCharsets.UTF_8));
            feed.flush();
            assertThat(eventually(() -> cli0("event-log", at(), "el:1").contains("change-of-value"))).isTrue();
            // a change of a watched object makes its enrollments again, and the others keep their state
            assertThat(serve.reload(config(yaml.replace("name: Level", "name: Tank level")))).isEqualTo(
                    Serve.Reload.DONE);
            assertThat(state(ObjectType.EVENT_ENROLLMENT, 1)).isZero();
            assertThat(state(ObjectType.EVENT_ENROLLMENT, 3)).isEqualTo(2);
            assertThat(lines.toString()).doesNotContain("configuration-error").contains(
                    "reload: done: 5 objects removed or changed, 5 objects added or changed");
        }
    }

    private String cli0(String... args) {
        try {
            return cli(args).out();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void aSubscriptionAndAnAlarmSurviveARestartWithAStateDirectory() throws Exception {
        Files.createDirectories(dir.resolve("kept"));
        String yaml = """
                device: {instance: 260205, name: Plant}
                state-dir: kept
                alarms: {recipients-from: [127.0.0.1]}
                objects:
                  - {id: nf:1, name: Forwarder}
                  - {id: el:1, name: Events}
                  - {id: ai:1, name: Level, value: 90, alarm: {class: 1, high: 80}}
                """ + CLASS;
        try (Serve serve = start(yaml, InputStream.nullInputStream())) {
            assertThat(eventually(() -> cli0("event-log", at(), "el:1").contains("high-limit"))).isTrue();
            assertThat(cli("recipients", "subscribe", at(), "nf:1", "device:5", "--for", "1d").code()).isZero();
            assertThat(cli("recipients", "add", at(), "1", "192.0.2.77").code()).isZero();
        }
        try (Serve serve = start(yaml, InputStream.nullInputStream())) {
            assertThat(cli("recipients", "show", at(), "nf:1").out()).contains("device:5");
            assertThat(cli("recipients", "show", at(), "1").out()).contains("192.0.2.77");
            assertThat(cli("event-log", at(), "el:1").out()).as("the records, and the interruption")
                    .contains("high-limit", "log-interrupted");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "{id: ai:1, name: A, alarm: {class: 2, high: 1}}|has no notification-class,2",
        "{id: ai:1, name: A, alarm: {high: 1}}|the key 'class' is missing",
        "{id: ai:1, name: A, alarm: {class: 1}}|give 'high', 'low' or both",
        "{id: ai:1, name: A, alarm: {class: 1, high: 1, low: 2}}|'low' is above 'high'",
        "{id: ai:1, name: A, alarm: {class: 1, high: 1, delay: 1500ms}}|delay: whole seconds",
        "{id: ai:1, name: A, alarm: {class: 1, high: 1, delay: 2d}}|delay: expected a duration",
        "{id: ai:1, name: A, alarm: {class: 1, high: 1, states: [1]}}|unknown key 'states'",
        "{id: bi:1, name: A, alarm: {class: 1, states: [active, inactive]}}|one state",
        "{id: mi:1, name: A, states: [X, Y], alarm: {class: 1, states: [X], fault-states: [X]}}|not both",
        "{id: bo:1, name: A, alarm: {class: 1}}|needs 'feedback'",
        "{id: bo:1, name: A, alarm: {class: 1, feedback: bo:1}}|same kind of value",
        "{id: tl:1, name: A, alarm: {class: 1, high: 1}, log: {object: ai:9}}|'alarm' is for an input",
        "{id: ai:1, name: A, notify: {}}|'notify' does not apply",
        "{id: nc:2, name: A, value: 1}|'value' does not apply",
        "{id: nc:2, name: A, writable: true}|only an output or a value",
        "{id: nc:2, name: A, notify: {priorities: [1, 2]}}|give three numbers",
        "{id: nc:2, name: A, notify: {recipients: [{to: 192.0.2.255.1}]}}|to: give device:INSTANCE",
        "{id: nc:2, name: A, notify: {recipients: [{to: 255.255.255.255}]}}|broadcast or multicast",
        "{id: nc:2, name: A, notify: {recipients: [{process-id: 1}]}}|the key 'to' is missing",
        "{id: nc:2, name: A, notify: {recipients: [{to: device:1, days: [monday]}]}}|days: expected mon",
        "{id: nc:2, name: A, notify: {recipients: [{to: device:1, from: \"18:00\", until: \"06:00\"}]}}|over midnight",
        "{id: nc:2, name: A, notify: {ack-required: [offnormal]}}|ack-required: expected to-offnormal",
        "{id: nf:1, name: A, forward: {process-id: -1}}|process-id: expected an integer",
        "{id: nf:1, name: A, forward: {recipients: [{to: device:7}]}}|its own device",
        "{id: el:1, name: A, log: {buffer: 3}}|buffer",
        "{id: ee:1, name: A}|needs 'watch'",
        "{id: ae:1, name: A}|needs 'alert'",
        "{id: ee:1, name: A, watch: {object: ai:9, class: 1, high: 1}}|is not an object of device 7",
        "{id: ee:1, name: A, watch: {object: ai:9, class: 1}}|exactly one condition",
        "{id: ee:1, name: A, watch: {object: ai:9, class: 1, high: 1, change: 2}}|exactly one condition",
    })
    void aRuleThatIsBrokenIsAnErrorWithItsPlace(String object, String message) {
        String yaml = "device: {instance: 7, name: Plant}\nobjects:\n" + CLASS + "  - " + object + "\n";
        assertThatThrownBy(() -> config(yaml)).isInstanceOf(CliException.class).hasMessageContaining(message)
                .hasMessageContaining("serve.yaml:4:");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', nullValues = "none", value = {
        "min: 10, max: 90, alarm: {class: 1, low: 15}|none|15.0",
        "min: -50, max: -10, alarm: {class: 1, low: -40}|none|-10.0",
        "alarm: {class: 1, high: -5}|none|-5.0",
        "alarm: {class: 1, high: 80}|none|0.0",
        "alarm: {class: 1, high: 80}|{object: ai:1, class: 1, low: 7}|7.0",
        "units: percent|{object: ai:1, class: 1, low: 7}|7.0",
    })
    void theValueBeforeTheFirstSampleIsNoAlarm(String keys, String watch, float value) {
        ServeConfig c = config("device: {instance: 7, name: Plant}\nobjects:\n" + CLASS + "  - {id: ai:1, name: A, "
                + keys + "}\n" + (watch == null ? "" : "  - {id: ee:1, name: E, watch: " + watch + "}\n"));
        ServeConfig.Device d = c.devices().get(0);
        assertThat(EventObjects.quiet(d, d.objects().get(1))).contains(new BACnetValue.Real(value));
    }

    @Test
    void theStateBeforeTheFirstSampleIsNoAlarm() {
        ServeConfig.Device d = config("device: {instance: 7, name: Plant}\nobjects:\n" + CLASS
                + "  - {id: bi:1, name: B, alarm: {class: 1, states: [inactive]}}\n"
                + "  - {id: mi:1, name: M, states: [Jam, Broken, Run], alarm: {class: 1, states: [Jam], "
                + "fault-states: [Broken]}}\n").devices().get(0);
        assertThat(EventObjects.quiet(d, d.objects().get(1))).contains(new BACnetValue.Enumerated(1));
        assertThat(EventObjects.quiet(d, d.objects().get(2))).contains(new BACnetValue.Unsigned(3));
    }
}
