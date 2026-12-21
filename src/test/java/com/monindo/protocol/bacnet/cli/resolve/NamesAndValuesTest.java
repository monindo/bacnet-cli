package com.monindo.protocol.bacnet.cli.resolve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NamesAndValuesTest {

    private static final ObjectIdentifier AI1 = new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1);

    @TempDir
    Path dir;

    @Test
    void objects() {
        for (String text : List.of("analog-input,1", "analog-input:1", "ai:1", "AI1", "0,1", "Ai:1", " ai1 ")) {
            assertThat(ObjectNames.identifier(text)).as(text).isEqualTo(AI1);
        }
        assertThat(ObjectNames.parse("Supply temperature")).isEqualTo(new ObjectNames.ObjectRef.Name(
                "Supply temperature"));
        assertThat(ObjectNames.parse("AHU1 supply")).isInstanceOf(ObjectNames.ObjectRef.Name.class);
        assertThat(ObjectNames.identifier("dev:1001").type()).isEqualTo(ObjectType.DEVICE);
        assertThat(ObjectNames.ABBREVIATIONS).containsEntry("mv", ObjectType.MULTI_STATE_VALUE)
                .containsEntry("tl", ObjectType.TREND_LOG);
        assertThat(ObjectNames.type("8")).isEqualTo(ObjectType.DEVICE);
        assertThat(ObjectNames.type("binary-value")).isEqualTo(ObjectType.BINARY_VALUE);
        usage(() -> ObjectNames.parse("ai:4194304"));
        usage(() -> ObjectNames.parse("nope:1"));
        usage(() -> ObjectNames.parse(" "));
        usage(() -> ObjectNames.identifier("Supply temperature"));
        usage(() -> ObjectNames.type("2000"));
    }

    @Test
    void properties() {
        assertThat(PropertyNames.parse("pv")).isEqualTo(PropertyIdentifier.PRESENT_VALUE);
        assertThat(PropertyNames.parse("Present_Value")).isEqualTo(PropertyIdentifier.PRESENT_VALUE);
        assertThat(PropertyNames.parse("85")).isEqualTo(PropertyIdentifier.PRESENT_VALUE);
        assertThat(PropertyNames.parse("sf")).isEqualTo(PropertyIdentifier.STATUS_FLAGS);
        assertThat(PropertyNames.parse("1000").value()).isEqualTo(1000L);
        usage(() -> PropertyNames.parse("speed"));
        usage(() -> PropertyNames.parse("99999999999"));
    }

    @Test
    void valuesFollowTheDatatype() {
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "21.5")).isEqualTo(new BACnetValue.Real(21.5f));
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "null")).isEqualTo(BACnetValue.Null.INSTANCE);
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "-1e3")).isEqualTo(new BACnetValue.Real(-1000f));
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "nan")).isEqualTo(new BACnetValue.Real(Float.NaN));
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "inf")).isEqualTo(new BACnetValue.Real(
                Float.POSITIVE_INFINITY));
        assertThat(parse(ObjectType.ANALOG_OUTPUT, "pv", "-inf")).isEqualTo(new BACnetValue.Real(
                Float.NEGATIVE_INFINITY));
        assertThat(parse(ObjectType.BINARY_OUTPUT, "pv", "active")).isEqualTo(new BACnetValue.Enumerated(1));
        assertThat(parse(ObjectType.BINARY_OUTPUT, "pv", "0")).isEqualTo(new BACnetValue.Enumerated(0));
        assertThat(parse(ObjectType.ANALOG_INPUT, "oos", "true")).isEqualTo(new BACnetValue.Bool(true));
        assertThat(parse(ObjectType.ANALOG_INPUT, "oos", "off")).isEqualTo(new BACnetValue.Bool(false));
        assertThat(parse(ObjectType.ANALOG_INPUT, "units", "degrees-celsius")).isEqualTo(new BACnetValue.Enumerated(
                62));
        assertThat(parse(ObjectType.ANALOG_INPUT, "reliability", "no_sensor")).isEqualTo(
                new BACnetValue.Enumerated(1));
        assertThat(parse(ObjectType.ANALOG_INPUT, "name", "  A name  ")).isEqualTo(
                BACnetValue.CharacterString.of("  A name  "));
        assertThat(parse(ObjectType.MULTI_STATE_VALUE, "pv", "2")).isEqualTo(new BACnetValue.Unsigned(2));
        assertThat(ValueParser.parse(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "auto", false, List.of("Off", "Auto"))).isEqualTo(new BACnetValue.Unsigned(2));
        assertThat(ValueParser.parse(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "Auto", false, List.of("auto", "Auto"))).isEqualTo(new BACnetValue.Unsigned(2));
        assertThat(ValueParser.needsStateTexts(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                "Auto")).isTrue();
        assertThat(ValueParser.needsStateTexts(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                "2")).isFalse();
        assertThat(ValueParser.parse(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.STATE_TEXT, OptionalLong.of(2),
                "Auto", false, List.of())).isEqualTo(BACnetValue.CharacterString.of("Auto"));
        usage(() -> ValueParser.parse(ObjectType.ANALOG_OUTPUT, PropertyIdentifier.PRIORITY_ARRAY, OptionalLong.of(8),
                "1.5", false, List.of()));
        assertThat(ValueParser.parse(ObjectType.ANALOG_OUTPUT, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "{\"type\":\"real\",\"value\":2.5}", true, List.of()))
                .isEqualTo(new BACnetValue.Real(2.5f));
        assertThat(ValueParser.parse(ObjectType.ANALOG_OUTPUT, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "2.5", true, List.of())).isEqualTo(new BACnetValue.Real(2.5f));
        assertThat(ValueParser.parse(ObjectType.ANALOG_INPUT, PropertyIdentifier.of(600), OptionalLong.empty(),
                "{\"type\":\"unsigned\",\"value\":7}", true, List.of())).isEqualTo(new BACnetValue.Unsigned(7));
        usage(() -> parse(ObjectType.ANALOG_OUTPUT, "pv", "warm"));
        usage(() -> parse(ObjectType.ANALOG_OUTPUT, "pv", "1e39"));
        usage(() -> parse(ObjectType.BINARY_OUTPUT, "pv", "maybe"));
        usage(() -> parse(ObjectType.ANALOG_INPUT, "oos", "perhaps"));
        usage(() -> parse(ObjectType.ANALOG_INPUT, "units", "furlongs"));
        usage(() -> parse(ObjectType.ANALOG_INPUT, "units", "99999999999"));
        usage(() -> parse(ObjectType.MULTI_STATE_VALUE, "pv", "-1"));
        usage(() -> parse(ObjectType.MULTI_STATE_VALUE, "pv", "99999999999999999999999"));
        usage(() -> parse(ObjectType.MULTI_STATE_VALUE, "pv", "Auto"));
        usage(() -> ValueParser.parse(ObjectType.MULTI_STATE_VALUE, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "Boost", false, List.of("Off", "Auto")));
        usage(() -> parse(ObjectType.ANALOG_INPUT, "event-time-stamps", "now"));
        usage(() -> ValueParser.parse(ObjectType.ANALOG_INPUT, PropertyIdentifier.of(600), OptionalLong.empty(),
                "7", false, List.of()));
        usage(() -> ValueParser.parse(ObjectType.ANALOG_OUTPUT, PropertyIdentifier.PRESENT_VALUE,
                OptionalLong.empty(), "{\"type\":", true, List.of()));
        usage(() -> parse(ObjectType.DEVICE, "utc-offset", "x"));
        assertThat(parse(ObjectType.DEVICE, "utc-offset", "-60")).isEqualTo(new BACnetValue.Signed(-60));
    }

    private static BACnetValue parse(ObjectType type, String property, String text) {
        return ValueParser.parse(type, PropertyNames.parse(property), OptionalLong.empty(), text, false, List.of());
    }

    private static void usage(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOfSatisfying(CliException.class,
                e -> assertThat(e.exitCode()).isEqualTo(ExitCode.USAGE));
    }

    @Test
    void addresses() {
        assertThat(Devices.address("192.0.2.30", Optional.empty()).toString()).isEqualTo("192.0.2.30:47808");
        assertThat(Devices.address("192.0.2.30:47809", Optional.empty()).socketAddress().getPort()).isEqualTo(47809);
        assertThat(Devices.address("link:0a", Optional.empty()).linkMac()).containsExactly(10);
        assertThat(Devices.address("sc:0102030405ab", Optional.empty()).isSecureConnect()).isTrue();
        BACnetAddress remote = Devices.address("192.0.2.1", Devices.remote(OptionalInt.of(5), "0a"));
        assertThat(remote.network()).isEqualTo(5);
        assertThat(Devices.remote(OptionalInt.empty(), null)).isEmpty();
        usage(() -> Devices.address("not an address", Optional.empty()));
        usage(() -> Devices.address("link:zz", Optional.empty()));
        usage(() -> Devices.remote(OptionalInt.of(5), null));
        usage(() -> Devices.remote(OptionalInt.of(0), "0a"));
        usage(() -> Devices.remote(OptionalInt.of(5), "0g"));
        assertThat(new Devices.Remote(1, new byte[] {1}).mac()).containsExactly(1);
    }

    @Test
    void pointsFiles() throws Exception {
        Path csv = dir.resolve("p.csv");
        Files.writeString(csv, "object,property\n\n# c\nai:1\n\"analog-input,2\", pv \n");
        assertThat(PointsFile.read(csv)).extracting(PointsFile.Point::object).containsExactly("ai:1",
                "analog-input,2");
        Files.writeString(csv, "analog-input,1,pv\n");
        usage(() -> PointsFile.read(csv));
        Files.writeString(csv, "\"ai:1\n");
        usage(() -> PointsFile.read(csv));
        Files.writeString(csv, "# nothing\n");
        usage(() -> PointsFile.read(csv));
        Files.writeString(csv, "ai:1\n".repeat(10_001));
        usage(() -> PointsFile.read(csv));
        Path yaml = dir.resolve("p.yml");
        Files.writeString(yaml, "- object: ai:1\n  color: red\n");
        usage(() -> PointsFile.read(yaml));
        Files.writeString(yaml, "- property: pv\n");
        usage(() -> PointsFile.read(yaml));
        usage(() -> PointsFile.read(dir.resolve("none.csv")));
        usage(() -> PointsFile.read(dir));
    }
}
