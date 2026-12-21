package com.monindo.protocol.bacnet.cli.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The reference pages in docs/ are the output of {@code bacnet describe --output md --page …}. Write them again with
 * {@code mvn -B test -Dtest=DescribeDriftTest -Dbacnet.regen=true}.
 */
class DescribeDriftTest {

    @ParameterizedTest
    @CsvSource({"commands, commands.md", "limits, limits.md", "names, names.md"})
    void theReferencePagesAreCurrent(String page, String name) throws IOException {
        CliRun r = CliRun.of("describe", "--output", "md", "--page", page);
        assertThat(r.code()).as(r.err()).isZero();
        String text = r.out().replace(System.lineSeparator(), "\n");
        Path file = Kb.basedir().resolve("docs/reference").resolve(name);
        if (Boolean.getBoolean("bacnet.regen")) {
            Files.writeString(file, text, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(file, StandardCharsets.UTF_8))
                .as("docs/reference/" + name + " is not the output of 'bacnet describe --output md --page " + page
                        + "': run mvn -B test -Dtest=DescribeDriftTest -Dbacnet.regen=true")
                .isEqualTo(text);
    }

    @Test
    void aWrongPageIsAUsageError() {
        assertThat(CliRun.of("describe", "--output", "md", "--page", "other").code()).isEqualTo(2);
        assertThat(CliRun.of("describe", "--page", "limits").code()).isEqualTo(2);
    }
}
