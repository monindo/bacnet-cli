package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.DeviceObjectPropertyReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The Schedule and Calendar objects of {@code serve}. */
class ServeSchedulesTest {

    private static final int DEVICE = 260401;
    private static final ObjectIdentifier SETPOINT = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier PUMP = ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 1);

    /** Every day at 00:00: 21 degrees; on the dates of the calendar: 16 degrees. */
    private static final String SITE = """
            device: {instance: 260401, name: Heating}
            writes: {allow-from: [127.0.0.1]}
            objects:
              - {id: "analog-value,1", name: Setpoint, value: 18, min: 5, max: 30%s}
              - {id: "analog-value,2", name: Private setpoint, value: 18}
              - id: calendar,1
                name: Holidays
                writable: %s
                calendar: {dates: [%s]}
              - id: schedule,1
                name: Office hours
                writable: %s
                schedule:
                  targets: ["analog-value,1"]
                  default: 18
                  priority: 14
                  weekly: {monday: ["00:00 21"], tuesday: ["00:00 21"], wednesday: ["00:00 21"],
                    thursday: ["00:00 21"], friday: ["00:00 21"], saturday: ["00:00 21"], sunday: ["00:00 21"]}
                  exceptions: [{calendar: "calendar,1", priority: 5, times: ["00:00 16"]}]
            """;

    @TempDir
    Path dir;
    private ServeSite site;

    @BeforeEach
    void site() throws Exception {
        site = new ServeSite(dir, Map.of("PATH", "/usr/bin:/bin"));
    }

    private static BACnetValue value(Serve serve, ObjectIdentifier object) {
        return serve.serverOf(DEVICE).orElseThrow().presentValue(object);
    }

    /** The Present_Value of this analog value, as the only member of a schedule. */
    private static String members(int instance) {
        return BACnetJson.write(Datatypes.listOf(DeviceObjectPropertyReference.TYPE), List.of(
                new DeviceObjectPropertyReference(ObjectIdentifier.of(ObjectType.ANALOG_VALUE, instance),
                        PropertyIdentifier.PRESENT_VALUE, Optional.empty(), Optional.empty())));
    }

    private static BACnetValue real(float v) {
        return new BACnetValue.Real(v);
    }

    @Test
    void aScheduleWritesItsTargetsAndFollowsItsCalendar() throws Exception {
        try (Serve serve = site.start(SITE.formatted("", "true", "\"****-**-**\"", "false"))) {
            assertThat(site.lines).contains("2 schedules and calendars");
            assertThat(value(serve, SETPOINT)).isEqualTo(real(16));
            CliRun shown = site.cli("schedule", "show", site.at(), "schedule,1");
            assertThat(shown.out()).as(shown.err()).contains("00:00 21", "calendar: calendar,1");
            CliRun denied = site.cli("write", site.at(), "analog-value,1", "25", "--priority", "8");
            assertThat(denied.out() + denied.err()).as("a target is not open to the network")
                    .contains("write-access-denied");

            assertThat(serve.reload(site.config(SITE.formatted("", "true", "", "false"))))
                    .isEqualTo(Serve.Reload.DONE);
            assertThat(value(serve, SETPOINT)).as("no holiday").isEqualTo(real(21));
            assertThat(serve.reload(site.config(SITE.formatted(", units: degrees-celsius", "true", "", "false"))))
                    .isEqualTo(Serve.Reload.DONE);
            assertThat(ServeSite.eventually(() -> value(serve, SETPOINT).equals(real(21))))
                    .as("a target that is made again gets the value").isTrue();
        }
    }

    @Test
    void aClientChangesOnlyAWritableScheduleAndReachesOnlyWritableObjects() throws Exception {
        Path text = Files.writeString(dir.resolve("week.yaml"), """
                value-type: real
                weekly: {monday: ["00:00 22"], tuesday: ["00:00 22"], wednesday: ["00:00 22"], thursday: ["00:00 22"],
                  friday: ["00:00 22"], saturday: ["00:00 22"], sunday: ["00:00 22"]}
                """);
        try (Serve serve = site.start(SITE.formatted("", "false", "", "false"))) {
            CliRun denied = site.cli("schedule", "set", site.at(), "schedule,1", text.toString());
            assertThat(denied.out() + denied.err()).contains("write-access-denied");
            assertThat(value(serve, SETPOINT)).isEqualTo(real(21));
        }
        site.lines.setLength(0);
        try (Serve serve = site.start(SITE.formatted("", "false", "", "true"))) {
            CliRun set = site.cli("schedule", "set", site.at(), "schedule,1", text.toString());
            assertThat(set.code()).as(set.err()).isZero();
            assertThat(ServeSite.eventually(() -> value(serve, SETPOINT).equals(real(22)))).isTrue();

            CliRun more = site.cli("write", site.at(), "schedule,1", members(2), "--json-value", "--property",
                    "list-of-object-property-references");
            assertThat(more.out() + more.err()).as("analog-value,2 is not writable").contains("write-access-denied");
            CliRun same = site.cli("write", site.at(), "schedule,1", members(1), "--json-value", "--property",
                    "list-of-object-property-references");
            assertThat(same.code()).as(same.err()).as("no new target").isZero();
            CliRun urgent = site.cli("write", site.at(), "schedule,1", "8", "--property", "priority-for-writing");
            assertThat(urgent.out() + urgent.err()).as("the file gives 14").contains("value-out-of-range");
        }
    }

    @Test
    void theProgramOfATargetCarriesOutTheWriteOfTheSchedule() throws Exception {
        Path script = Files.writeString(dir.resolve("pump.sh"), "#!/bin/sh\necho \"$BACNET_VALUE $BACNET_PRIORITY "
                + "$BACNET_SOURCE\" >> \"" + dir.resolve("log.txt") + "\"\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        try (Serve serve = site.start("""
                device: {instance: 260401, name: Heating}
                objects:
                  - {id: "binary-output,1", name: Pump, writable: true, on-write: {exec: [./pump.sh]}}
                  - id: schedule,1
                    name: Always
                    schedule: {targets: ["binary-output,1"], default: active, priority: 12}
                """)) {
            assertThat(value(serve, PUMP)).isEqualTo(new BACnetValue.Enumerated(1));
            assertThat(ServeSite.eventually(() -> Files.exists(dir.resolve("log.txt")))).isTrue();
            assertThat(ServeSite.eventually(() -> serve.metrics().contains("bacnet_serve_on_write_runs_total 1")))
                    .isTrue();
            assertThat(serve.metrics()).contains("bacnet_server_scheduled_writes_total{device=\"260401\"} 1",
                    "bacnet_serve_on_write_failures_total 0");
        }
        assertThat(dir.resolve("log.txt")).hasContent("active 12 schedule,1");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "{targets: []} | give 'targets'",
            "{targets: ['ao:9']} | has no analog-output",
            "{targets: ['ai:1']} | not an output or a value",
            "{targets: ['av:1', 'av:1']} | given twice",
            "{targets: ['av:1', 'bo:1']} | same kind of value",
            "{targets: ['av:3']} | takes its value from a source",
            "{targets: ['av:1'], default: 99} | is not a value of",
            "{targets: ['av:1'], default: warm} | not a real value",
            "{targets: ['av:1'], value-type: unsigned} | the targets take real",
            "{targets: ['av:1'], weekly: {monday: ['08:00 20', '08:00 21']}} | same time",
            "{targets: ['av:1'], exceptions: [{calendar: 'calendar,7', priority: 1, times: []}]} | has no calendar",
            "{targets: ['av:1'], from: '2027-**-01'} | out of range",
            "{targets: ['av:1'], hours: 3} | hours"})
    void aScheduleThatCannotWorkIsAnErrorOfTheFile(String schedule, String message) {
        String yaml = """
                device: {instance: 260401, name: Heating}
                objects:
                  - {id: "analog-input,1", name: Input}
                  - {id: "analog-value,1", name: Setpoint, value: 18, min: 5, max: 30}
                  - {id: "analog-value,3", name: Measured, source: {static: 3}}
                  - {id: "binary-output,1", name: Pump}
                  - {id: "schedule,1", name: S, schedule: %s}
                """.formatted(schedule);
        assertThatThrownBy(() -> site.config(yaml)).isInstanceOf(CliException.class).hasMessageContaining(message);
    }

    @Test
    void aCalendarTakesEachFormOfDate() {
        assertThat(site.config("""
                device: {instance: 260401, name: Heating}
                objects:
                  - id: calendar,1
                    name: Holidays
                    calendar:
                      dates: ["****-12-25", {date: "2027-01-01"}, {from: "2027-07-05", to: "2027-07-16"},
                              {week-n-day: "5,1,1"}]
                  - {id: "calendar,2", name: Empty}
                """).devices().get(0).objects().get(0).schedule().orElseThrow())
                .isInstanceOfSatisfying(ScheduleSpec.Calendar.class, c -> assertThat(c.dates()).hasSize(4));
        assertThatThrownBy(() -> site.config("""
                device: {instance: 260401, name: Heating}
                objects: [{id: "calendar,1", name: C, calendar: {dates: [{priority: 1}]}}]
                """)).isInstanceOf(CliException.class).hasMessageContaining("dates");
        assertThatThrownBy(() -> site.config("""
                device: {instance: 260401, name: Heating}
                objects: [{id: "analog-value,1", name: V, calendar: {dates: []}}]
                """)).isInstanceOf(CliException.class).hasMessageContaining("does not apply");
    }
}
