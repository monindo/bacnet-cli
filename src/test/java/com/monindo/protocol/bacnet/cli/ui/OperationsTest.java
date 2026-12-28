package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.mcp.McpTools;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The table of the operations: typed arguments, and no way to an option. */
class OperationsTest {

    /** Paths that show what was asked. */
    private static final Operations.Paths PATHS = new Operations.Paths() {
        @Override
        public String file(String reference) {
            return "/f/" + reference;
        }

        @Override
        public String set(List<String> references) {
            return "/set/" + references.size();
        }

        @Override
        public String ede(List<String> references) {
            return "/ede/" + references.size();
        }

        @Override
        public String keptDirectory(String area, String name) {
            return "/kept/" + area + "/" + name;
        }

        @Override
        public String keptFile(String area, String name) {
            return "/kept/" + area + "/" + name;
        }

        @Override
        public String configuration(String number) {
            return "/serve/" + number;
        }
    };

    private static Operations.Call call(String name, Object args) {
        return Operations.call(Operations.find(name).orElseThrow(), args, null);
    }

    @Test
    void aReadHasTheReadOnlyLockAndItsPositionsAfterTheSeparator() {
        Operations.Call c = call("discover", Map.of("wait", "3s", "deep", true, "max", 10L));
        assertThat(c.words(PATHS)).containsExactly("discover", "--output=json", "--read-only", "--wait=3s", "--deep",
                "--max=10");
        assertThat(c.shown(PATHS)).isEqualTo("discover --wait=3s --deep --max=10");
        c = call("props", Map.of("device", "--yes", "object", "ao:1"));
        assertThat(c.words(PATHS)).containsExactly("props", "--output=json", "--read-only", "--", "--yes", "ao:1");
        assertThat(c.shown(PATHS)).isEqualTo("props -- --yes ao:1");
    }

    @Test
    void aChangeHasNeitherTheLockNorTheAnswer() {
        Operations.Call c = call("write", Map.of("device", "6001", "object", "ao:1", "value", "it's 5", "priority", 8L));
        assertThat(c.words(PATHS)).containsExactly("write", "--output=json", "--priority=8", "--", "6001", "ao:1", "it's 5");
        assertThat(c.shown(PATHS)).isEqualTo("write --priority=8 6001 ao:1 'it'\\''s 5'");
        assertThat(Operations.ALL).filteredOn(Operations.Operation::changes).extracting(Operations.Operation::name)
                .contains("write", "relinquish", "ack", "restore", "probe-write").doesNotContain("sim", "watch", "probe");
    }

    @Test
    void theTableAgreesWithTheProgram() throws Exception {
        Map<String, Object> texts = OperationTexts.of(JsonReader.readObject(CliRun.of("describe", "--output", "json")
                .out()));
        assertThat(texts).hasSameSizeAs(Operations.ALL);
        Map<?, ?> program = JsonReader.readObject(CliRun.of("describe", "--output", "json").out());
        for (Operations.Operation o : Operations.ALL) {
            Map<?, ?> c = program;
            for (String w : o.command()) {
                c = ((List<?>) c.get("commands")).stream().map(x -> (Map<?, ?>) x).filter(x -> w.equals(x.get("name")))
                        .findFirst().orElseThrow();
            }
            List<String> outputs = ((List<?>) c.get("outputs")).stream().map(String::valueOf).toList();
            if (!o.format().isEmpty()) {
                assertThat(outputs).as(o.name()).contains(o.format()).containsAll(o.formats());
            }
            List<Operations.Arg> positions = o.args().stream().filter(a -> a.option() == null).toList();
            List<?> parameters = (List<?>) c.get("parameters");
            for (int i = 0; i < parameters.size(); i++) {
                if (Boolean.TRUE.equals(((Map<?, ?>) parameters.get(i)).get("required"))) {
                    if (i == positions.size()) {
                        assertThat(o.fixed()).as(o.name()).anyMatch(f -> !f.startsWith("--"));
                        continue;
                    }
                    assertThat(positions.get(i).required()).as(o.name() + " " + i).isTrue();
                }
            }
            assertThat(positions).as(o.name()).hasSizeLessThanOrEqualTo(parameters.size());
            for (Object x : (List<?>) c.get("options")) {
                Map<?, ?> option = (Map<?, ?>) x;
                if (Boolean.TRUE.equals(option.get("required"))) {
                    List<?> names = (List<?>) option.get("names");
                    assertThat(o.args().stream().anyMatch(a -> names.contains(a.option())
                            && (a.required() || o.name().equals("sim"))) // one device, or a gateway
                            || o.fixed().stream().anyMatch(f -> names.stream().anyMatch(n -> f.startsWith(n + "="))))
                            .as(o.name() + " " + names).isTrue();
                }
            }
        }
    }

    @Test
    void theTableDefinesEachOperationOnce() {
        assertThat(Operations.ALL).extracting(Operations.Operation::name).doesNotHaveDuplicates();
        for (Operations.Operation o : Operations.ALL) {
            assertThat(o.args()).as(o.name()).extracting(Operations.Arg::name).doesNotHaveDuplicates();
            assertThat(o.args()).as(o.name()).extracting(Operations.Arg::option).doesNotContain("--yes", "--dry-run",
                    "--output");
        }
    }

    @Test
    void aFileIsAReferenceAndAFormatIsOneOfTheTable() {
        assertThat(call("file-put", Map.of("device", "1", "object", "file:1", "file", "u:1")).words(PATHS))
                .endsWith("--", "1", "file:1", "/f/u:1");
        assertThat(call("ede-diff", Map.of("before", List.of("u:1", "u:2"), "after", List.of("u:3"))).words(PATHS))
                .endsWith("--", "/ede/2", "/ede/1");
        assertThat(call("sc-cert", Map.of("set", "lab", "names", List.of("hub"))).words(PATHS))
                .endsWith("--", "/kept/sc/lab", "hub");
        assertThat(call("serve-check", Map.of("configuration", 0L)).words(PATHS)).endsWith("--check", "--",
                "/serve/0");
        for (String bad : List.of("../x", "a/b", ".hidden", "", "a b")) {
            assertThatThrownBy(() -> call("sc-cert", Map.of("set", bad, "names", List.of("hub")))).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        Operations.Operation discover = Operations.find("discover").orElseThrow();
        assertThat(Operations.call(discover, null, "csv").words(PATHS)).contains("--output=csv");
        assertThatThrownBy(() -> Operations.call(discover, null, "table"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> call("reinit", Map.of("device", "1", "state", "explode")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(call("sim", Map.of("bind", "127.0.0.1", "port", 1L)).globals()).contains("--site", "--bbmd");
    }

    @Test
    void badArgumentsAreRefused() {
        List<Object> bad = List.of("text", Map.of(), Map.of("device", 1L, "object", "ao:1"),
                Map.of("device", "", "object", "ao:1"), Map.of("device", "1\n", "object", "ao:1"),
                Map.of("device", "1", "object", "x".repeat(Operations.MAX_TEXT + 1)),
                Map.of("device", "1", "object", "ao:1", "yes", true),
                Map.of("device", "1", "object", "ao:1", "index", -1L), Map.of("object", "ao:1"),
                Map.of("device", "1", "object", "ao:1", "index", "1"),
                Map.of("device", "1", "object", "ao:1", "properties", List.of()),
                Map.of("device", "1", "object", "ao:1", "properties", "units"));
        for (Object args : bad) {
            assertThatThrownBy(() -> call("read", args)).as(String.valueOf(args))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (Object args : List.of(Map.of("wait", "soon"), Map.of("wait", 3L), Map.of("deep", "true"))) {
            assertThatThrownBy(() -> call("discover", args)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(call("read", Map.of("device", "1", "object", "ao:1", "properties", List.of("units"))).words(PATHS))
                .endsWith("--", "1", "ao:1", "units");
        assertThat(Operations.find("mcp")).isEmpty();
        assertThat(Operations.find("ui")).isEmpty();
        assertThat(Operations.find(7L)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ack", "acknowledge", "objects", "props", "event-log"})
    void anOperationOfThePageIsNotAToolForAnAgent(String name) {
        assertThat(McpTools.find(name, true)).isEmpty();
        assertThat(McpTools.find(name, false)).isEmpty();
    }
}
