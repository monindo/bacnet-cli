package com.monindo.protocol.bacnet.cli.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CommandLines;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The {@code bacnet …} command lines of the README and of the written pages of {@code docs/}: each command and option
 * must exist in this version. The generated reference pages are checked by {@link DescribeDriftTest}.
 */
class DocExamplesTest {

    private static final Set<String> GENERATED = Set.of("commands.md", "limits.md", "names.md");

    @Test
    void eachCommandLineOfTheDocumentationExists() throws IOException, JsonException {
        Path base = Kb.basedir();
        List<Path> pages = new ArrayList<>();
        pages.add(base.resolve("README.md"));
        try (Stream<Path> s = Files.walk(base.resolve("docs"))) {
            s.filter(p -> p.toString().endsWith(".md"))
                    .filter(p -> !GENERATED.contains(p.getFileName().toString()))
                    .sorted()
                    .forEach(pages::add);
        }
        CommandLines commandLines = CommandLines.ofThisVersion();
        int checked = 0;
        for (Path p : pages) {
            for (String line : CommandLines.of(Files.readString(p, StandardCharsets.UTF_8))) {
                commandLines.check(base.relativize(p).toString(), line);
                checked++;
            }
        }
        assertThat(checked).as("command lines found").isGreaterThan(50);
    }
}
