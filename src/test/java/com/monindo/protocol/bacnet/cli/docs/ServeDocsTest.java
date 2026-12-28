package com.monindo.protocol.bacnet.cli.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.cli.serve.ServeConfigReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The examples of {@code serve} in the documentation and the skills are valid, and the guide gives the real image. */
class ServeDocsTest {

    @TempDir
    Path dir;

    /** The {@code yaml} blocks of a page that hold a {@code serve} configuration. */
    private static List<String> configurations(String page) {
        List<String> blocks = new ArrayList<>();
        StringBuilder b = null;
        int indent = 0;
        for (String line : page.split("\n", -1)) {
            if (b == null && line.strip().equals("```yaml")) {
                b = new StringBuilder();
                indent = line.indexOf('`');
            } else if (b != null && line.strip().equals("```")) {
                String text = b.toString();
                if (text.contains("objects:")) {
                    blocks.add(text);
                }
                b = null;
            } else if (b != null) {
                int cut = 0;
                while (cut < indent && cut < line.length() && line.charAt(cut) == ' ') {
                    cut++;
                }
                b.append(line.substring(cut)).append('\n');
            }
        }
        return blocks;
    }

    @Test
    void eachServeExampleIsAValidFile() throws IOException {
        Path base = Kb.basedir();
        List<Path> pages = new ArrayList<>();
        for (Path root : List.of(base.resolve("docs"),
                base.resolve("src/main/resources/com/monindo/protocol/bacnet/cli/skills"))) {
            try (Stream<Path> s = Files.walk(root)) {
                s.filter(p -> p.toString().endsWith(".md")).sorted().forEach(pages::add);
            }
        }
        Files.writeString(dir.resolve("manual.pdf"), "the file that the examples of File objects publish");
        int checked = 0;
        for (Path p : pages) {
            for (String yaml : configurations(Files.readString(p, StandardCharsets.UTF_8))) {
                String text = yaml.replaceAll("(?m)^state-dir: .*$", "");
                assertThat(ServeConfigReader.parse(text, dir.resolve("serve.yaml")).devices()).as(base.relativize(p)
                        .toString()).isNotEmpty();
                checked++;
            }
        }
        assertThat(checked).as("serve examples found").isGreaterThanOrEqualTo(4);
    }

    @Test
    void theGuideGivesTheDockerfileOfTheRepository() throws IOException {
        Path base = Kb.basedir();
        String guide = Files.readString(base.resolve("docs/how-to/run-serve-as-a-service.md"), StandardCharsets.UTF_8);
        int start = guide.indexOf("```dockerfile\n") + "```dockerfile\n".length();
        String block = guide.substring(start, guide.indexOf("```", start));
        assertThat(block).isEqualTo(Files.readString(base.resolve("container/Dockerfile"), StandardCharsets.UTF_8));
        assertThat(block).contains("USER 10001:10001").doesNotContain("USER root");
    }
}
