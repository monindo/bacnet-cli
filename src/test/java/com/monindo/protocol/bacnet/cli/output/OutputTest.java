package com.monindo.protocol.bacnet.cli.output;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.Recipients;
import com.monindo.protocol.bacnet.type.Address;
import com.monindo.protocol.bacnet.type.Recipient;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class OutputTest {

    @Test
    void textCannotControlTheTerminal() {
        assertThat(Text.escape("a\u001b[2Jb")).isEqualTo("a\\u001b[2Jb");
        assertThat(Text.escape("l1\nl2\r\tx")).isEqualTo("l1\\nl2\\r\\tx");
        assertThat(Text.escape("\u0085\u2028\u2029\u007f")).isEqualTo("\\u0085\\u2028\\u2029\\u007f");
        assertThat(Text.escape("\ud800x")).isEqualTo("\\ud800x");
        assertThat(Text.escape("x\udc00")).isEqualTo("x\\udc00");
        assertThat(Text.escape("😀 é")).isEqualTo("😀 é");
        assertThat(Text.escape(null)).isEmpty();
        assertThat(Text.oneLine("x".repeat(400))).hasSizeLessThan(310).endsWith("…");
    }

    @Test
    void tablesAlignAndEscape() {
        String t = new Table("A", "LONG HEADER").row("x\ny", null).row(1, "é😀").render();
        assertThat(t.lines()).containsExactly("A     LONG HEADER", "x\\ny", "1     é😀");
        assertThat(new Table("A").size()).isZero();
    }

    @Test
    void csvCellsThatStartAFormulaAreNeutralised() {
        for (String formula : new String[] {"=cmd", "+cmd", "-cmd", "@cmd", "\tcmd", "\rcmd", "=1+1", "-1+cmd"}) {
            assertThat(Csv.parse(Csv.line(List.of(formula)).replace("\r\n", ""))).as(formula)
                    .first().asString().startsWith("'");
        }
        for (String plain : new String[] {"-1", "+2.5", "-1.0E-5", "-Infinity", "a=b", "'=x", ""}) {
            assertThat(Csv.field(plain)).isEqualTo(plain);
        }
    }

    @Test
    void csvQuotesWhatItMust() {
        assertThat(Csv.line(Arrays.asList("a", "b,c", "d\"e", null, " f", "g\nh"))).isEqualTo(
                "a,\"b,c\",\"d\"\"e\",,\" f\",\"g\nh\"\r\n");
        assertThat(Csv.parse("a, \"b,c\" ,\"d\"\"e\",")).containsExactly("a", "b,c", "d\"e", "");
        assertThat(Csv.parse("")).containsExactly("");
        assertThatThrownBy(() -> Csv.parse("\"a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Csv.parse("\"a\"b")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void namesOfTheStandard() {
        assertThat(Names.of(Names.Kind.UNITS, 62)).contains("degrees-celsius");
        assertThat(Names.of(Names.Kind.UNITS, 99_999)).isEmpty();
        assertThat(Names.value(Names.Kind.RELIABILITY, "communication-failure")).contains(12L);
        assertThat(Names.value(Names.Kind.POLARITY, "sideways")).isEmpty();
        assertThat(Names.Kind.DEVICE_STATUS.prefix()).isEqualTo("device-status");
    }

    @Test
    void aListOfOneElementIsStillAList() {
        BACnetValue file = new BACnetValue.ObjectId(new ObjectIdentifier(ObjectType.FILE, 1));
        assertThat(Values.elements(file)).containsExactly(file);
        BACnetValue two = new BACnetValue.ValueList(List.of(file, file));
        assertThat(Values.elements(two)).hasSize(2);
        assertThat(Values.elements(new BACnetValue.ValueList(List.of()))).isEmpty();
        assertThat(Values.display(ObjectType.DEVICE, PropertyIdentifier.BACKUP_AND_RESTORE_STATE,
                new BACnetValue.Enumerated(0), Values.Labels.NONE)).isEqualTo("idle");
    }

    @Test
    void recipientsOfTheTimeForAPerson() {
        BACnetValue device = recipient("device:1001");
        BACnetValue ip = recipient("192.0.2.10");
        BACnetValue remote = recipient("net:5:0a");
        BACnetValue all = Recipient.TYPE.encode(new Recipient.OfAddress(new Address(0,
                new BACnetValue.OctetString(new byte[0]))));
        for (String property : List.of("time-synchronization-recipients", "utc-time-synchronization-recipients",
                "restart-notification-recipients")) {
            assertThat(time(property, new BACnetValue.ValueList(List.of(device, ip, remote, all)))).isEqualTo(
                    "[device:1001, 192.0.2.10:47808, net 5 mac 0a, net 0 mac (broadcast)]");
            assertThat(time(property, ip)).as("a list of one").isEqualTo("192.0.2.10:47808");
            assertThat(time(property, new BACnetValue.ValueList(List.of()))).isEqualTo("[]");
        }
        for (BACnetValue wrong : List.of(new BACnetValue.Unsigned(7), new BACnetValue.Constructed(1, List.of()),
                new BACnetValue.Constructed(9, List.of(new BACnetValue.Unsigned(1))))) {
            assertThat(time("time-synchronization-recipients", wrong)).isEqualTo(Values.plain(wrong));
        }
    }

    private static BACnetValue recipient(String text) {
        return Recipient.TYPE.encode(Recipients.parse(text).orElseThrow());
    }

    private static String time(String property, BACnetValue value) {
        return Values.display(ObjectType.DEVICE, PropertyNames.parse(property), value, Values.Labels.NONE);
    }

    @Test
    void valuesForAPerson() {
        Values.Labels celsius = new Values.Labels(OptionalInt.of(62), List.of(), Optional.empty(), Optional.empty());
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Real(21.5f), celsius)).isEqualTo("21.5 degrees-celsius");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Real(21f), new Values.Labels(OptionalInt.of(99_999), List.of(), Optional.empty(),
                        Optional.empty()))).isEqualTo("21 units 99999");
        Values.Labels texts = new Values.Labels(OptionalInt.empty(), List.of("Off", "On"), Optional.of("Stopped"),
                Optional.of("Running"));
        assertThat(Values.display(ObjectType.BINARY_OUTPUT, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Enumerated(1), texts)).isEqualTo("active (Running)");
        assertThat(Values.display(ObjectType.BINARY_OUTPUT, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Enumerated(7), texts)).isEqualTo("7");
        assertThat(Values.display(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Unsigned(2), texts)).isEqualTo("2 (On)");
        assertThat(Values.display(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                new BACnetValue.Unsigned(9), texts)).isEqualTo("9");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.STATUS_FLAGS,
                new BACnetValue.BitString(true, false, false, true), Values.Labels.NONE))
                .isEqualTo("in-alarm, out-of-service");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.RELIABILITY,
                new BACnetValue.Enumerated(12), Values.Labels.NONE)).isEqualTo("communication-failure");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.EVENT_STATE,
                new BACnetValue.Enumerated(0), Values.Labels.NONE)).isEqualTo("normal");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.UNITS,
                new BACnetValue.Enumerated(98), Values.Labels.NONE)).isEqualTo("percent");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.OBJECT_TYPE,
                new BACnetValue.Enumerated(0), Values.Labels.NONE)).isEqualTo("analog-input");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.OBJECT_TYPE,
                new BACnetValue.Enumerated(200), Values.Labels.NONE)).isEqualTo("proprietary-200");
        assertThat(Values.display(ObjectType.ANALOG_INPUT, PropertyIdentifier.OBJECT_TYPE,
                new BACnetValue.Enumerated(5000), Values.Labels.NONE)).isEqualTo("5000");
        assertThat(Values.display(ObjectType.ANALOG_OUTPUT, PropertyIdentifier.PRIORITY_ARRAY,
                new BACnetValue.ValueList(Collections.nCopies(40, BACnetValue.Null.INSTANCE)), Values.Labels.NONE))
                .endsWith("… 8 more]");
        assertThat(Values.plain(BACnetValue.Null.INSTANCE)).isEqualTo("null");
        assertThat(Values.plain(new BACnetValue.Bool(true))).isEqualTo("true");
        assertThat(Values.plain(new BACnetValue.Unsigned(-1))).isEqualTo("18446744073709551615");
        assertThat(Values.plain(new BACnetValue.Signed(-5))).isEqualTo("-5");
        assertThat(Values.plain(new BACnetValue.DoubleValue(1.5))).isEqualTo("1.5");
        assertThat(Values.plain(new BACnetValue.OctetString(new byte[] {1, (byte) 0xab}))).isEqualTo("01ab");
        assertThat(Values.plain(new BACnetValue.BitString(true, false))).isEqualTo("10");
        assertThat(Values.plain(new BACnetValue.Date(2026, 12, 20, BACnetValue.Date.UNSPECIFIED)))
                .isEqualTo("2026-12-20");
        assertThat(Values.plain(new BACnetValue.Date(-1, 12, -1, -1))).isEqualTo("****-12-**");
        assertThat(Values.plain(new BACnetValue.Time(8, 5, 0, 0))).isEqualTo("08:05:00.00");
        assertThat(Values.plain(new BACnetValue.ObjectId(new ObjectIdentifier(ObjectType.DEVICE, 1))))
                .isEqualTo("device,1");
        assertThat(Values.plain(new BACnetValue.ValueList(Collections.nCopies(33, new BACnetValue.Unsigned(1)))))
                .endsWith("… 1 more]");
        assertThat(Values.plain(new BACnetValue.Constructed(0, List.of(new BACnetValue.Unsigned(1)))))
                .contains("constructed");
        assertThat(Values.number(1e20f)).isEqualTo("1.0E20");
        assertThat(Values.json(null)).isNull();
        assertThat(Values.analog(ObjectType.ANALOG_VALUE)).isTrue();
    }
}
