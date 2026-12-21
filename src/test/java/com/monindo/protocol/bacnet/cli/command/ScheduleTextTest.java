package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.output.LineDiff;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScheduleTextTest {

    private static ScheduleText.Parsed read(String text) {
        return ScheduleText.read(Yaml.readMap(text, "test.yaml"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"real", "double", "unsigned", "signed", "enumerated", "boolean", "text"})
    void eachValueTypeReadsBackWhatItWrites(String type) {
        String value = switch (type) {
            case "real", "double" -> "21.5";
            case "unsigned" -> "3";
            case "signed" -> "-4";
            case "enumerated" -> "active";
            case "boolean" -> "true";
            default -> "'it''s on'";
        };
        String text = "value-type: " + type + "\nweekly:\n  monday: [\"07:00 " + value + "\", \"08:00:30 null\"]\n"
                + "  saturday: [\"12:00:00.50 " + value + "\"]\n";
        ScheduleText.Parsed p = read(text);
        assertThat(p.valueType()).isEqualTo(type);
        String written = ScheduleText.write(List.of("header"), type, p.weekly(), Optional.empty());
        assertThat(written).startsWith("# header\n").contains("value-type: " + type);
        assertThat(read(written).weekly()).isEqualTo(p.weekly());
    }

    @Test
    void exceptionsReadBackWhatTheyWrite() {
        String text = """
                value-type: real
                exceptions:
                  - date: "2026-12-25"
                    priority: 10
                    times: ["00:00 16"]
                  - date: "****-**-** dow=6"
                    priority: 11
                    times: []
                  - from: "2026-07-14"
                    to: "2026-08-15"
                    priority: 16
                    times: ["08:00 18", "17:00 null"]
                  - week-n-day: "12,*,7"
                    priority: 1
                    times: []
                  - calendar: calendar,3
                    priority: 9
                    times: []
                """;
        ScheduleText.Parsed p = read(text);
        assertThat(p.exceptions()).get().asList().hasSize(5);
        assertThat(p.weekly()).isEmpty();
        String written = ScheduleText.write(List.of(), "real", Optional.empty(), p.exceptions());
        assertThat(written).contains("date: \"2026-12-25\"", "date: \"****-**-** dow=6\"", "week-n-day: \"12,*,7\"",
                "calendar: calendar,3", "from: \"2026-07-14\"");
        assertThat(read(written).exceptions()).isEqualTo(p.exceptions());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "weekly:\n  monday: []\n",
        "value-type: complex\nweekly:\n  monday: []\n",
        "value-type: real\nweekly:\n  monday: [\"7h 1\"]\n",
        "value-type: real\nweekly:\n  monday: [\"07:00 warm\"]\n",
        "value-type: boolean\nweekly:\n  monday: [\"07:00 yes\"]\n",
        "value-type: text\nweekly:\n  monday: [\"07:00 unquoted\"]\n",
        "value-type: null\nweekly:\n  monday: [\"07:00 1\"]\n",
        "value-type: real\nexceptions:\n  - priority: 1\n    times: []\n",
        "value-type: real\nexceptions:\n  - date: \"2026-02-30\"\n    priority: 1\n    times: []\n",
        "value-type: real\nexceptions:\n  - date: \"2026-01-01\"\n    priority: 17\n    times: []\n",
        "value-type: real\nexceptions:\n  - date: \"2026-01-01\"\n    times: []\n",
        "value-type: real\nexceptions:\n  - from: \"2026-01-01\"\n    priority: 1\n    times: []\n",
        "value-type: real\nexceptions:\n  - week-n-day: \"13\"\n    priority: 1\n    times: []\n",
        "value-type: real\nexceptions:\n  - calendar: analog-value,1\n    priority: 1\n    times: []\n",
        "value-type: real\nexceptions:\n  - date: \"2026-01-01\"\n    priority: 1\n    times: []\n    extra: 1\n",
        "value-type: real\nother: 1\nexceptions: []\n"})
    void aFileThatIsNotValidIsRefused(String text) {
        assertThatThrownBy(() -> read(text)).isInstanceOf(CliException.class);
    }

    @Test
    void valuesAndTypesHaveATextForm() {
        assertThat(ScheduleText.typeOf(new BACnetValue.Real(1f))).contains("real");
        assertThat(ScheduleText.typeOf(new BACnetValue.Unsigned(1))).contains("unsigned");
        assertThat(ScheduleText.typeOf(new BACnetValue.Null())).isEmpty();
        assertThat(ScheduleText.value(new BACnetValue.Enumerated(0))).isEqualTo("inactive");
        assertThat(ScheduleText.value(new BACnetValue.Enumerated(5))).isEqualTo("5");
        List<DailySchedule> days = new ArrayList<>();
        days.add(new DailySchedule(List.of(new TimeValue(new BACnetValue.Time(6, 0, 0, 0),
                new BACnetValue.Real(1f)))));
        assertThat(ScheduleText.write(List.of(), "real", Optional.of(days), Optional.of(List.<SpecialEvent>of())))
                .contains("monday: [\"06:00 1\"]", "tuesday: []", "exceptions: []");
    }

    @Test
    void theLineDiffShowsTheChangedLinesWithContext() {
        assertThat(LineDiff.diff("a\nb\n", "a\nb\n")).isEmpty();
        assertThat(LineDiff.diff("1\n2\n3\n4\n5\n6\n7\n", "1\n2\n3\nX\n5\n6\n7\n"))
                .containsExactly("  2", "  3", "- 4", "+ X", "  5", "  6");
        String big = "x\n".repeat(LineDiff.MAX_LINES + 1);
        assertThat(LineDiff.diff(big, "y\n")).hasSize(LineDiff.MAX_LINES + 2);
    }
}
