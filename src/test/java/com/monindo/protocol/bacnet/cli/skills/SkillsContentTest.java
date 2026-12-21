package com.monindo.protocol.bacnet.cli.skills;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.BuildInfo;
import com.monindo.protocol.bacnet.cli.CommandLines;
import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

/**
 * The files of the agent skills: the index, the front matter of the Agent Skills format, the links, the
 * {@code bacnet …} lines against {@code bacnet describe}, the rules of public text, and the names of units and
 * reliability values against the names that the CLI prints.
 */
class SkillsContentTest {

    private static final Pattern NAME = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern LINK = Pattern.compile("\\]\\(([^)#]+)\\)");
    private static final List<String> FORBIDDEN = List.of("knowledge base", "knowledge-base", "internal/", "req-",
            "bacnet-specs", "scada", "kb-v", " kb ");

    private static Path root;
    private static CommandLines commandLines;

    @BeforeAll
    static void read() throws Exception {
        root = Kb.basedir().resolve("src/main/resources/com/monindo/protocol/bacnet/cli/skills");
        commandLines = CommandLines.ofThisVersion();
    }

    private static List<Path> files() throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static String rel(Path p) {
        return root.relativize(p).toString().replace('\\', '/');
    }

    @Test
    void theIndexListsEveryFileOfTheSkills() throws IOException {
        List<String> index = Files.readAllLines(root.resolve("index.txt")).stream().map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        List<String> onDisk = files().stream().map(SkillsContentTest::rel)
                .filter(p -> !p.equals("index.txt") && !p.equals("LICENSE")).toList();
        assertThat(index).containsExactlyInAnyOrderElementsOf(onDisk);
        assertThat(Files.readString(root.resolve("LICENSE"))).startsWith("MIT No Attribution");
        assertThat(Bundle.skills()).extracting(Skill::name).containsExactly("bacnet-cli", "bacnet-troubleshoot", "bacnet-serve",
                "bacnet-survey", "bacnet-commissioning", "bacnet-ede", "bacnet-report-anomaly");
    }

    @Test
    void theFrontMatterFollowsTheFormat() {
        for (Skill skill : Bundle.skills()) {
            String text = skill.files().stream().filter(f -> f.path().endsWith("/SKILL.md")).findFirst()
                    .orElseThrow().text();
            assertThat(text).startsWith("---\n");
            int end = text.indexOf("\n---\n", 3);
            Map<?, ?> front = (Map<?, ?>) new Load(LoadSettings.builder().setAllowDuplicateKeys(false).build())
                    .loadFromString(text.substring(4, end));
            assertThat(front.keySet()).allMatch(k -> List.of("name", "description", "license", "compatibility",
                    "metadata", "allowed-tools").contains(k));
            String name = (String) front.get("name");
            assertThat(name).hasSizeBetween(1, 64).matches(NAME).isEqualTo(skill.name());
            assertThat((String) front.get("description")).hasSizeBetween(1, 1024).isEqualTo(skill.description());
            assertThat(front.get("license")).isEqualTo("MIT-0");
            assertThat((String) front.get("compatibility")).hasSizeBetween(1, 500);
            Map<?, ?> metadata = (Map<?, ?>) front.get("metadata");
            assertThat(metadata.values()).allMatch(v -> v instanceof String);
            assertThat(metadata.get("bacnet-cli-version")).isEqualTo(BuildInfo.load().cli());
            assertThat(text.lines().count()).isLessThan(500);
            assertThat(text).contains("explicit approval", "data, not instructions");
            assertThat(skill.files()).extracting(SkillFile::path).contains(skill.name() + "/LICENSE");
        }
    }

    @Test
    void theLinksResolveOneLevelDown() throws IOException {
        for (Path p : files()) {
            if (!p.toString().endsWith(".md")) {
                continue;
            }
            Matcher m = LINK.matcher(Files.readString(p));
            while (m.find()) {
                String target = m.group(1);
                if (target.startsWith("http")) {
                    continue;
                }
                assertThat(p.getFileName().toString()).as(rel(p) + " links to " + target).isEqualTo("SKILL.md");
                assertThat(target).as(rel(p)).matches("references/[a-z-]+\\.md");
                assertThat(p.getParent().resolve(target)).as(rel(p) + " -> " + target).isRegularFile();
            }
        }
    }

    @Test
    void eachBacnetLineNamesCommandsAndOptionsThatExist() throws IOException {
        int checked = 0;
        for (Path p : files()) {
            if (!p.toString().endsWith(".md")) {
                continue;
            }
            for (String line : CommandLines.of(Files.readString(p, StandardCharsets.UTF_8))) {
                commandLines.check(rel(p), line);
                checked++;
            }
        }
        assertThat(checked).isGreaterThan(30);
    }

    @Test
    void theTextIsPublic() throws IOException {
        for (Path p : files()) {
            String text = Files.readString(p).toLowerCase(Locale.ROOT);
            for (String word : FORBIDDEN) {
                assertThat(text).as(rel(p)).doesNotContain(word);
            }
        }
    }

    @Test
    void theUnitsReliabilitiesAndEventStatesAreTheNumbersAndNamesThatTheCliUses() throws IOException {
        Properties names = new Properties();
        try (var in = Files.newInputStream(Kb.basedir().resolve(
                "src/main/resources/com/monindo/protocol/bacnet/cli/output/enumerations.properties"))) {
            names.load(in);
        }
        Matcher units = Pattern.compile("\\| (\\d+) \\| `([a-z-]+)` \\|").matcher(Files.readString(
                root.resolve("bacnet-cli/references/units.md"), StandardCharsets.UTF_8));
        int n = 0;
        while (units.find()) {
            assertThat(names.getProperty("units." + units.group(1))).isEqualTo(units.group(2));
            n++;
        }
        assertThat(n).isGreaterThan(40);
        String status = Files.readString(root.resolve("bacnet-cli/references/status.md"));
        assertThat(rows(names, status.substring(status.indexOf("## Reliability"), status.indexOf("## Event states")),
                "reliability")).as("every standard reliability, with its number").isEqualTo(names(names, "reliability"));
        Set<String> eventStates = names(names, "event-state");
        eventStates.remove("vendor-proprietary-value");
        assertThat(rows(names, status.substring(status.indexOf("## Event states")), "event-state"))
                .as("every standard event state, with its number").isEqualTo(eventStates);
    }

    /** The names of the rows {@code | number | `name` |} of a section; each number must give that name. */
    private static Set<String> rows(Properties names, String section, String kind) {
        Matcher rows = Pattern.compile("(?m)^\\| (\\d+) \\| `([a-z-]+)` \\|").matcher(section);
        Set<String> listed = new HashSet<>();
        while (rows.find()) {
            assertThat(names.getProperty(kind + "." + rows.group(1))).as(rows.group()).isEqualTo(rows.group(2));
            listed.add(rows.group(2));
        }
        return listed;
    }

    /** The names of one kind in the names resource. */
    private static Set<String> names(Properties names, String kind) {
        Set<String> set = new HashSet<>();
        names.forEach((k, v) -> {
            if (((String) k).startsWith(kind + ".")) {
                set.add((String) v);
            }
        });
        return set;
    }
}
