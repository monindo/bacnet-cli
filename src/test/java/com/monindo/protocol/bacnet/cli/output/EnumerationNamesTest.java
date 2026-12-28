package com.monindo.protocol.bacnet.cli.output;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The names resource of {@link Names} against the enumerations registry of the knowledge base. The forge CI checks
 * the knowledge base out next to this repository; a build without it (a public source release) skips this test. Write
 * the resource again with {@code mvn -B test -Dtest=EnumerationNamesTest -Dbacnet.regen=true}.
 */
class EnumerationNamesTest {

    private static final Path REGISTRY = Path.of("..", "bacnet-specs", "knowledge-base", "registries",
            "enumerations.json");
    private static final Path RESOURCE = Path.of("src", "main", "resources", "com", "monindo", "protocol", "bacnet",
            "cli", "output", "enumerations.properties");
    private static final Map<Names.Kind, String> REGISTRY_NAMES = new EnumMap<>(Map.of(
            Names.Kind.UNITS, "BACnetEngineeringUnits",
            Names.Kind.RELIABILITY, "BACnetReliability",
            Names.Kind.EVENT_STATE, "BACnetEventState",
            Names.Kind.BINARY_PV, "BACnetBinaryPV",
            Names.Kind.POLARITY, "BACnetPolarity",
            Names.Kind.DEVICE_STATUS, "BACnetDeviceStatus",
            Names.Kind.SERVICES, "BACnetServicesSupported",
            Names.Kind.BACKUP_STATE, "BACnetBackupState",
            Names.Kind.LIFE_SAFETY_OPERATION, "BACnetLifeSafetyOperation"));

    @Test
    void theResourceFollowsTheRegistry() throws Exception {
        Assumptions.assumeTrue(Files.isRegularFile(REGISTRY), "no knowledge base next to this repository");
        assertThat(REGISTRY_NAMES).containsOnlyKeys(Names.Kind.values());
        Map<?, ?> registry = (Map<?, ?>) JsonReader.read(Files.readString(REGISTRY, StandardCharsets.UTF_8),
                new JsonReader.Limits(8 << 20, 32, 2_000_000, 1 << 16));
        Map<?, ?> enumerations = (Map<?, ?>) registry.get("enumerations");
        StringBuilder text = new StringBuilder()
                .append("# The names of the standard values of some enumerations. Written by EnumerationNamesTest; "
                        + "do not edit.\n")
                .append("# Write it again: mvn -B test -Dtest=EnumerationNamesTest -Dbacnet.regen=true\n");
        for (Names.Kind kind : Names.Kind.values()) {
            List<?> entries = (List<?>) ((Map<?, ?>) enumerations.get(REGISTRY_NAMES.get(kind))).get("entries");
            Map<Long, String> byValue = new TreeMap<>(Comparator.naturalOrder());
            for (Object e : entries) {
                Map<?, ?> entry = (Map<?, ?>) e;
                byValue.putIfAbsent((Long) entry.get("value"), (String) entry.get("name"));
            }
            byValue.forEach((v, n) -> text.append(kind.prefix()).append('.').append(v).append('=').append(n)
                    .append('\n'));
        }
        if (Boolean.getBoolean("bacnet.regen")) {
            Files.writeString(RESOURCE, text, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(RESOURCE, StandardCharsets.UTF_8))
                .as("enumerations.properties is not current: write it again with -Dbacnet.regen=true")
                .isEqualTo(text.toString());
    }
}
