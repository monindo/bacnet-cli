package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The table of what the page does for each command, argument and option: it always agrees with the program. */
class UiCoverageTest {

    private record Row(String command, String item, String kind, String view, String text) {
    }

    private static List<Row> table() throws Exception {
        return Files.readAllLines(Path.of("src/test/resources/ui-coverage.tsv")).stream().skip(1)
                .map(l -> l.split("\t", -1)).map(c -> new Row(c[0], c[1], c[2], c[3], c[4])).toList();
    }

    private static void walk(Map<?, ?> command, String prefix, Set<String> items) {
        String name = (prefix + " " + command.get("name")).strip();
        items.add(name + "|");
        for (Object p : (List<?>) command.get("parameters")) {
            Map<?, ?> m = (Map<?, ?>) p;
            items.add(name + "|" + (m.get("label") == null ? m.get("name") : m.get("label")));
        }
        options(command, name, items);
        for (Object c : (List<?>) command.get("commands")) {
            walk((Map<?, ?>) c, name, items);
        }
    }

    private static void options(Map<?, ?> command, String name, Set<String> items) {
        for (Object o : (List<?>) command.get("options")) {
            List<?> names = (List<?>) ((Map<?, ?>) o).get("names");
            items.add(name + "|" + names.get(names.size() - 1));
        }
    }

    @Test
    void theTableHasEachCommandArgumentAndOption() throws Exception {
        Map<?, ?> program = JsonReader.readObject(CliRun.of("describe", "--output", "json").out());
        Set<String> items = new LinkedHashSet<>();
        options(program, "(global)", items);
        for (Object c : (List<?>) program.get("commands")) {
            walk((Map<?, ?>) c, "", items);
        }
        items.add("__complete|"); // hidden: the shell calls it
        assertThat(table()).extracting(r -> r.command() + "|" + r.item()).containsExactlyInAnyOrderElementsOf(items);
    }

    @Test
    void eachRowHasAPlaceOrAReason() throws Exception {
        for (Row r : table()) {
            assertThat(r.text()).as(r.toString()).isNotBlank();
            assertThat(r.kind()).as(r.toString()).isIn("control", "exception");
        }
    }

    /** A row that is not an exception has an operation that takes it, or is in this short list. */
    @Test
    void eachControlHasItsOperation() throws Exception {
        Set<String> done = new LinkedHashSet<>();
        for (Operations.Operation o : Operations.ALL) {
            String command = String.join(" ", o.command());
            done.add(command + "|");
            o.fixed().stream().filter(f -> f.startsWith("--")).forEach(f -> done.add(command + "|" + f.replaceAll("=.*",
                    "")));
            o.args().stream().filter(a -> a.option() != null).forEach(a -> done.add(command + "|" + a.option()
                    .replaceAll("[=:].*", "")));
        }
        Set<String> page = Set.of("mcp|", "mcp|--allow-write", "mcp|--validate-each-write", // a command to copy
                "probe|--file", "probe-write|--file"); // the command names its report
        List<String> groups = List.of("audit", "bbmd", "ede", "file", "recipients", "sc", "schedule", "site", "skills");
        assertThat(table()).filteredOn(r -> r.kind().equals("control") && !r.command().equals("(global)")
                && (r.item().isEmpty() || r.item().startsWith("--")) && !(r.item().isEmpty()
                        && groups.contains(r.command()))).extracting(r -> r.command() + "|" + r.item())
                .filteredOn(i -> !page.contains(i)).isSubsetOf(done);
    }

    /** Each operation has its place in the page. */
    @Test
    void thePageUsesEachOperation() throws Exception {
        StringBuilder page = new StringBuilder();
        try (Stream<Path> s = Files.list(Path.of("src/main/resources/com/monindo/protocol/bacnet/cli/ui"))) {
            for (Path p : (Iterable<Path>) s.filter(f -> f.toString().endsWith(".js"))::iterator) {
                page.append(Files.readString(p));
            }
        }
        assertThat(Operations.ALL).extracting(Operations.Operation::name).allSatisfy(n -> assertThat(page.toString())
                .contains("'" + n + "'"));
    }
}
