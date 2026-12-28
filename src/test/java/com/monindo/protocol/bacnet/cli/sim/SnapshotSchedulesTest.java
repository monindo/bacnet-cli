package com.monindo.protocol.bacnet.cli.sim;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import com.monindo.protocol.bacnet.server.LocalObject;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import com.monindo.protocol.bacnet.type.SpecialEventPeriod;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A snapshot of a device with a schedule becomes a simulated device that executes it. */
class SnapshotSchedulesTest {

    @TempDir
    Path dir;

    private static TimeValue midnight(float value) {
        return new TimeValue(new BACnetValue.Time(0, 0, 0, 0), new BACnetValue.Real(value));
    }

    private static DeviceObjectPropertyReference target(ObjectIdentifier object, Optional<ObjectIdentifier> device) {
        return new DeviceObjectPropertyReference(object, PropertyIdentifier.PRESENT_VALUE, Optional.empty(), device);
    }

    @Test
    void theSimulationKeepsTheScheduleAndWritesNoOtherDevice() throws Exception {
        ObjectIdentifier setpoint = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
        BACnetValue.Date any = new BACnetValue.Date(-1, -1, -1, -1);
        Path snapshot = dir.resolve("plant.json");
        try (TestSite plant = TestSite.empty(dir.resolve("plant"))) {
            plant.addDevice(6200, (byte) 6, "Plant", b -> b.allowRemoteScheduleTargets(true),
                    LocalObject.analogValue(1, "Setpoint").writable().build(),
                    LocalObject.calendar(1, "Every day").dateList(List.of(new CalendarEntry.OfDate(any))).build(),
                    LocalObject.schedule(1, "Hours").scheduleDefault(new BACnetValue.Real(1))
                            .weeklySchedule(Collections.nCopies(7, new DailySchedule(List.of(midnight(2)))))
                            .exceptionSchedule(List.of(new SpecialEvent(new SpecialEventPeriod.OfCalendarReference(
                                    ObjectIdentifier.of(ObjectType.CALENDAR, 1)), List.of(midnight(3)), 4)))
                            .scheduleTargets(List.of(target(setpoint, Optional.empty()), target(setpoint,
                                    Optional.of(ObjectIdentifier.of(ObjectType.DEVICE, 6201))))).build());
            CliRun r = plant.run("snapshot", "6200", "--file", snapshot.toString());
            assertThat(r.code()).as(r.err()).isZero();
        }
        int port = TestPorts.udp();
        try (TestSite site = TestSite.empty(dir.resolve("site")).realNetwork()) {
            TestSite.Running sim = site.start("--bind", "127.0.0.1", "--port", String.valueOf(port), "--broadcast",
                    "127.0.0.1", "--yes", "sim", "--from", snapshot.toString(), "--device", "6200", "--allow-write",
                    "127.0.0.1", "--duration", "60s");
            assertThat(sim.waitFor("running:")).as(sim.out().toString()).isTrue();
            assertThat(sim.out().toString()).contains("schedule,1: 1 target left out").doesNotContain("not simulated");
            assertThat(cli(site, port, "read", "analog-value,1", "present-value")).contains("3.0");
            assertThat(cli(site, port, "read", "schedule,1", "weekly-schedule", "reliability")).contains("2.0",
                    "{\"type\":\"enumerated\",\"value\":0}");
            String out = cli(site, port, "write", "schedule,1", "{\"type\":\"real\",\"value\":7.0}",
                    "--json-value", "--property", "schedule-default");
            assertThat(cli(site, port, "read", "schedule,1", "schedule-default")).as(out).contains("7.0");
        }
    }

    private static String cli(TestSite site, int port, String command, String... args) throws Exception {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port", String.valueOf(TestPorts.udp()),
                "--broadcast", "127.0.0.1", "--yes", command, "127.0.0.1:" + port));
        all.addAll(List.of(args));
        CliRun r = site.run(all.toArray(String[]::new));
        assertThat(r.code()).as(r.err()).isZero();
        return r.out();
    }
}
