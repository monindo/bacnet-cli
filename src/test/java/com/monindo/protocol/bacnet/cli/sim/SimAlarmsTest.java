package com.monindo.protocol.bacnet.cli.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.Address;
import com.monindo.protocol.bacnet.type.DaysOfWeek;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.EventParameter;
import com.monindo.protocol.bacnet.type.FloatingLimitParameter;
import com.monindo.protocol.bacnet.type.OutOfRangeParameter;
import com.monindo.protocol.bacnet.type.Recipient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The alarms of {@code sim --from}: they work as in the device of the snapshot, and reach nobody by default. */
class SimAlarmsTest {

    private static final String[] NONE = {};

    @TempDir
    Path dir;
    private TestSite site;
    private Path snapshot;
    private int port;
    private int recipientPort;

    @BeforeEach
    void takeASnapshot() throws Exception {
        port = TestPorts.udp();
        recipientPort = TestPorts.udp();
        ObjectIdentifier level = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
        try (TestSite plant = TestSite.empty(dir.resolve("plant"))) {
            plant.addDevice(6100, (byte) 6, "Plant", b -> b.allowBroadcastRecipients(true),
                    LocalObject.notificationClass(3, "Critical").priorities(10, 20, 200)
                            .ackRequired(new EventTransitions(true, false, false)).recipients(List.of(
                                    to(recipientPort, new byte[] {127, 0, 0, 1}),
                                    to(47_808, new byte[] {-1, -1, -1, -1}))).build(),
                    LocalObject.analogValue(1, "Tank level").commandable().relinquishDefault(new BACnetValue.Real(5)).eventReporting(reporting(
                            EventType.OUT_OF_RANGE)).outOfRange(new LocalObject.OutOfRange(80, 0, 1, true, false, 0))
                            .build(),
                    LocalObject.binaryInput(1, "Tank door").eventReporting(reporting(EventType.CHANGE_OF_STATE))
                            .changeOfState(new LocalObject.ChangeOfState(List.of(1), List.of(), 0)).build(),
                    LocalObject.binaryOutput(2, "Plant pump").eventReporting(reporting(EventType.COMMAND_FAILURE))
                            .commandFailure(0).build(),
                    LocalObject.eventEnrollment(1, "Very high").monitors(level, PropertyIdentifier.PRESENT_VALUE)
                            .eventReporting(reporting(EventType.OUT_OF_RANGE)).eventParameters(
                                    new EventParameter.OfOutOfRange(new OutOfRangeParameter(0, -10, 95, 1))).build(),
                    LocalObject.trendLog(1, "History").build(),
                    LocalObject.eventEnrollment(2, "Setpoint").monitors(level, PropertyIdentifier.PRESENT_VALUE)
                            .eventReporting(reporting(EventType.FLOATING_LIMIT)).eventParameters(
                                    new EventParameter.OfFloatingLimit(new FloatingLimitParameter(0,
                                            new DeviceObjectPropertyReference(level, PropertyIdentifier.PRESENT_VALUE,
                                                    Optional.empty(), Optional.empty()), 5, 5, 1))).build(),
                    LocalObject.eventEnrollment(3, "New records").monitors(ObjectIdentifier.of(ObjectType.TREND_LOG,
                            1), PropertyIdentifier.STATUS_FLAGS).eventReporting(reporting(
                                    EventType.CHANGE_OF_STATUS_FLAGS)).eventParameters(
                                    new EventParameter.OfChangeOfStatusFlags(
                                            new com.monindo.protocol.bacnet.type.ChangeOfStatusFlagsParameter(0,
                                                    new com.monindo.protocol.bacnet.type.StatusFlags(true, false,
                                                            false, false)))).build(),
                    LocalObject.eventLog(1, "Events").bufferSize(20).build(),
                    LocalObject.alertEnrollment(1, "Alerts").eventReporting(LocalObject.EventReporting.alerts(3, 1))
                            .build(),
                    LocalObject.notificationForwarder(1, "Forwarder").build());
            snapshot = dir.resolve("plant.json");
            CliRun r = plant.run("snapshot", "6100", "--file", snapshot.toString());
            assertThat(r.code()).as(r.err()).isZero();
        }
        site = TestSite.empty(dir.resolve("site")).realNetwork();
    }

    @AfterEach
    void stop() {
        if (site != null) {
            site.close();
        }
    }

    private static LocalObject.EventReporting reporting(EventType type) {
        return new LocalObject.EventReporting(3, NotifyType.ALARM, type, EventTransitions.ALL, EventTransitions.NONE, 1,
                1, 1);
    }

    private static Destination to(int port, byte[] ip) {
        byte[] mac = {ip[0], ip[1], ip[2], ip[3], (byte) (port >> 8), (byte) port};
        return new Destination(new DaysOfWeek(true, true, true, true, true, true, true),
                new BACnetValue.Time(0, 0, 0, 0), new BACnetValue.Time(23, 59, 59, 99),
                new Recipient.OfAddress(new Address(0, new BACnetValue.OctetString(mac))), 9, false,
                EventTransitions.ALL);
    }

    private static String[] on(int port, String[] first, String... more) {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port", String.valueOf(port),
                "--yes"));
        if (!List.of(first).contains("--broadcast")) {
            all.addAll(List.of("--broadcast", "127.0.0.1"));
        }
        all.addAll(List.of(first));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    private TestSite.Running sim(String... options) throws Exception {
        TestSite.Running sim = site.start(on(port, options.length > 0 && options[0].equals("--gateway") ? new String[] {
            "sim", "--from", snapshot.toString()} : new String[] {"sim", "--from", snapshot.toString(), "--device",
                "6100"}, options));
        assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
        return sim;
    }

    private CliRun cli(String... args) {
        return site.run(on(TestPorts.udp(), args));
    }

    private String at() {
        return "127.0.0.1:" + port;
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(100);
        }
        return condition.getAsBoolean();
    }

    @Test
    void theAlarmsWorkAndReachNobodyByDefault() throws Exception {
        TestSite.Running listen = site.start(on(recipientPort, NONE, "--output", "jsonl", "listen", "--duration",
                "6s"));
        TestSite.Running sim = sim("--allow-write", "127.0.0.1", "--duration", "60s");
        assertThat(sim.out().toString()).contains("alarms: 7 objects report events, sent to nobody",
                "acknowledgements: refused; changes of the recipients: refused",
                "notification-class,3: 2 recipients left out",
                "binary-output,2: time-delay: 1 s in place of 0");
        CliRun nc = cli("recipients", "show", at(), "3");
        assertThat(nc.out()).contains("\"recipients\": []");
        assertThat(cli("read", at(), "nc:3", "priority").out()).contains("10", "20", "200");

        CliRun write = cli("write", at(), "av:1", "97", "--priority", "8");
        assertThat(write.code()).as(write.err()).isZero();
        assertThat(eventually(() -> {
            String a = cli("alarms", at()).out();
            return a.contains("analog-value,1") && a.contains("event-enrollment,1") && a.contains("high-limit");
        })).as("the point and the enrollment").isTrue();
        assertThat(cli("event-log", at(), "el:1").out()).contains("high-limit", "analog-value,1");
        CliRun ack = cli("ack", at(), "av:1", "to-offnormal");
        assertThat(ack.code()).as("nobody acknowledges by default").isEqualTo(4);
        assertThat(cli("recipients", "add", at(), "3", "192.0.2.1").code())
                .as("--allow-write does not open the recipients").isEqualTo(4);
        assertThat(cli("write", at(), "bo:2", "active", "--priority", "8").code()).isZero();
        Thread.sleep(1500);
        assertThat(cli("alarms", at()).out()).as("the equipment follows the command")
                .doesNotContain("binary-output,2");
        CliRun heard = listen.end();
        assertThat(heard.out()).as("the recipient of the snapshot gets nothing").isEmpty();
        sim.interrupt();
    }

    @Test
    void aRecipientOfTheOptionsGetsTheAlarmsAndTheAcknowledgement() throws Exception {
        TestSite.Running listen = site.start(on(recipientPort, NONE, "--output", "jsonl", "listen", "--count", "3",
                "--duration", "30s"));
        TestSite.Running sim = sim("--allow-write", "127.0.0.1", "--notify", "127.0.0.1:" + recipientPort,
                "--allow-ack", "127.0.0.1", "--allow-recipients", "127.0.0.1", "--duration", "60s");
        assertThat(sim.out().toString()).contains("sent to 127.0.0.1:" + recipientPort,
                "acknowledgements: permitted from 127.0.0.1; changes of the recipients: permitted from 127.0.0.1");
        assertThat(cli("write", at(), "av:1", "85", "--priority", "8").code()).isZero();
        assertThat(eventually(() -> listen.out().toString().contains("high-limit"))).isTrue();
        CliRun ack = cli("ack", at(), "av:1", "to-offnormal");
        assertThat(ack.code()).as(ack.err()).isZero();
        assertThat(cli("write", at(), "av:1", "20", "--priority", "8").code()).isZero();
        CliRun heard = listen.end();
        assertThat(heard.out()).contains("\"toState\":\"high-limit\"", "\"priority\":10", "ACK_NOTIFICATION");
        CliRun add = cli("recipients", "add", at(), "3", "192.0.2.1");
        assertThat(add.code()).as(add.err()).isZero();
        sim.interrupt();
    }

    @Test
    void theRecipientsOfTheSnapshotStayOnlyOnRequestAndNeverABroadcast() throws Exception {
        TestSite.Running sim = sim("--keep-recipients", "--duration", "30s");
        assertThat(sim.out().toString()).contains("sent to the recipients of the snapshot",
                "notification-class,3: 1 recipient left out: a broadcast");
        assertThat(cli("recipients", "show", at(), "3").out()).contains("127.0.0.1:" + recipientPort)
                .doesNotContain("255.255.255.255");
        sim.interrupt();
    }

    @Test
    void theDevicesBehindAGatewayKeepTheirAlarms() throws Exception {
        TestSite.Running sim = sim("--gateway", "7000", "--network", "5", "--virtual-network", "6", "--allow-write",
                "127.0.0.1", "--allow-ack", "127.0.0.1", "--duration", "60s");
        String[] device = {"--broadcast", at()};
        CliRun write = cli(with(device, "write", "6100", "av:1", "85", "--priority", "8"));
        assertThat(write.code()).as(write.err()).isZero();
        CliRun ack = cli(with(device, "ack", "6100", "av:1", "to-offnormal"));
        assertThat(ack.code()).as(ack.err()).isZero();
        sim.interrupt();
    }

    private static String[] with(String[] first, String... more) {
        List<String> all = new ArrayList<>(List.of(first));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    @Test
    void theOptionsOfTheAlarmsAreChecked() throws Exception {
        String s = snapshot.toString();
        for (String[] bad : new String[][] {{"--notify", "255.255.255.255"}, {"--notify", "somewhere"},
            {"--allow-ack", "host.example"}, {"--allow-recipients", "x"}}) {
            assertThat(cli(with(new String[] {"sim", "--from", s, "--device", "6100"}, bad)).err())
                    .as(String.join(" ", bad)).contains(bad[0] + ":");
        }
        Files.createDirectories(dir.resolve("ede"));
        assertThat(cli("sim", "--ede", dir.resolve("ede").toString(), "--prefix", "P", "--device", "1",
                "--keep-recipients").err()).contains("go with --from");
    }
}
