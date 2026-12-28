package com.monindo.protocol.bacnet.cli.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.Json;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet mcp --allow-write}: the write tools, the list of the site profile, and the confirmation. */
class McpWriteTest {

    private static final String PROFILE = """
            aliases:
              devices: { boiler: 6001, plant-room: 192.0.2.30 }
            mcp:
              writable:
                - { device: boiler, object: ao:1, priorities: [8, 9] }
            """;
    private static final Map<String, Object> MODERN_META = Map.of(
            "io.modelcontextprotocol/protocolVersion", "2026-07-28",
            "io.modelcontextprotocol/clientCapabilities", Map.of("elicitation", Map.of("form", Map.of())));

    @TempDir
    Path dir;

    private TestSite site;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir.resolve("site"));
        profile(PROFILE);
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private void profile(String text) throws Exception {
        Files.writeString(site.sites().resolve("plant.yaml"), text);
    }

    private McpTestClient mcp(String... options) throws Exception {
        List<String> args = new java.util.ArrayList<>(List.of("--timeout", "500ms", "--retries", "0", "--site",
                "plant", "mcp"));
        args.addAll(List.of(options));
        return McpTestClient.cli(site.host(), args.toArray(String[]::new));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private static String text(Map<String, Object> r) {
        return (String) map(((List<?>) r.get("content")).get(0)).get("text");
    }

    private String presentValue() {
        CliRun r = site.run("read", "6001", "ao:1");
        assertThat(r.code()).as(r.err()).isZero();
        return r.out();
    }

    private List<String> audit() throws Exception {
        Path f = site.state().resolve("audit.jsonl");
        return Files.exists(f) ? Files.readAllLines(f) : List.of();
    }

    private static Map<String, Object> write(Object value, long priority) {
        return Map.of("device", "boiler", "object", "ao:1", "value", String.valueOf(value), "priority", priority);
    }

    @Test
    void allowWriteNeedsAProfileThatListsWhatAnAgentMayWrite() throws Exception {
        CliRun r = site.run("mcp", "--allow-write");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("--allow-write needs a site profile");
        assertThat(site.run("--site", "plant", "mcp", "--validate-each-write").err())
                .contains("--validate-each-write goes with --allow-write");
        assertThat(site.run("--site", "plant", "--yes", "mcp", "--allow-write").err())
                .contains("--yes and --dry-run do not apply");
        assertThat(site.run("--site", "plant", "--read-only", "mcp", "--allow-write").err())
                .contains("the changes are refused, because --read-only is given");
        profile("read-only: true\n" + PROFILE);
        assertThat(site.run("--site", "plant", "mcp", "--allow-write").err()).contains("is read-only");
        profile("aliases: { devices: { boiler: 6001 } }\n");
        assertThat(site.run("--site", "plant", "mcp", "--allow-write").err()).contains("has no mcp.writable list");
        profile(PROFILE.replace("device: boiler", "device: plant-room"));
        r = site.run("--site", "plant", "mcp", "--allow-write");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("plant.yaml:5:", "the device 'plant-room' is not an instance");
        profile(PROFILE.replace("object: ao:1", "object: Valve"));
        assertThat(site.run("--site", "plant", "mcp", "--allow-write").err())
                .contains("the object 'Valve' is not an identifier");
        profile(PROFILE.replace("[8, 9]", "[8, 17]"));
        assertThat(site.run("--site", "plant", "mcp", "--allow-write").err())
                .contains("a priority is an integer from 1 to 16");
        profile(PROFILE.replace("[8, 9]", "[]"));
        assertThat(site.run("--site", "plant", "mcp", "--allow-write").err())
                .contains("'priorities' lists 1 to 16 write priorities");
    }

    @Test
    void theListOfTheProfileIsTheGateOfTheWriteTools() throws Exception {
        try (McpTestClient c = mcp("--allow-write")) {
            c.initialize();
            assertThat(c.err()).contains("write tools for device 6001 analog-output,1 at priorities 8, 9",
                    "the list of the profile is the only gate");
            List<?> tools = (List<?>) c.result("tools/list", null).get("tools");
            Map<String, Object> write = tools.stream().map(McpWriteTest::map)
                    .filter(t -> t.get("name").equals("write")).findFirst().orElseThrow();
            assertThat((String) write.get("description")).contains("Allowed: device 6001 analog-output,1 at "
                    + "priorities 8, 9.");
            assertThat(map(write.get("annotations"))).containsEntry("readOnlyHint", false)
                    .containsEntry("destructiveHint", true);
            assertThat(tools.stream().map(t -> map(t).get("name"))).contains("relinquish");

            Map<String, Object> r = c.call("write", write(42, 8));
            assertThat(r).as(String.valueOf(r)).containsEntry("isError", false);
            assertThat(presentValue()).contains("42");
            r = c.call("write", Map.of("device", "6001", "object", "Valve", "value", "43", "priority", 9L));
            assertThat(r).as(String.valueOf(r)).containsEntry("isError", false);

            r = c.call("write", write(50, 5));
            assertThat(r).containsEntry("isError", true);
            assertThat(text(r)).contains("exit code 5", "priority 5 is not in its mcp.writable list",
                    "Nothing was sent");
            r = c.call("write", Map.of("device", "6001", "object", "msv:1", "value", "2", "priority", 8L));
            assertThat(text(r)).contains("device 6001 multi-state-value,1 is not in its mcp.writable list");
            assertThat(presentValue()).contains("42");

            r = c.call("relinquish", Map.of("device", "boiler", "object", "ao:1", "priority", 8L));
            assertThat(r).as(String.valueOf(r)).containsEntry("isError", false);
            r = c.call("relinquish", Map.of("device", "boiler", "object", "ao:1", "priority", 9L));
            assertThat(r).as(String.valueOf(r)).containsEntry("isError", false);
            assertThat(presentValue()).doesNotContain("42").doesNotContain("43");

            Map<String, Object> read = c.call("read", Map.of("device", "6001", "object", "ao:1"));
            assertThat(read).containsEntry("isError", false);
        }
        List<String> lines = audit();
        assertThat(lines).hasSize(4);
        assertThat(lines).allMatch(l -> l.contains("\"via\":\"mcp\"") && l.contains("\"site\":\"plant\""));
        assertThat(lines.get(0)).contains("\"command\":\"write\"", "\"priority\":8", "\"result\":\"ok\"");
        assertThat(lines.get(2)).contains("\"command\":\"relinquish\"");
    }

    @Test
    void anObjectWithoutAPriorityArrayIsWrittenWithoutAPriority() throws Exception {
        ObjectIdentifier av2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
        ObjectIdentifier av3 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 3);
        ScriptedDevice device = site.addScripted(1009, (byte) 9);
        device.put(av2, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(5f));
        device.put(av3, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(5f));
        device.put(av3, PropertyIdentifier.PRIORITY_ARRAY, new BACnetValue.Unsigned(0)); // not an array of 16 slots
        profile("default-priority: 8\n" + PROFILE + "    - { device: 6001, object: bo:1 }\n"
                + "    - { device: 1009, object: av:2 }\n    - { device: 1009, object: av:3 }\n");
        try (McpTestClient c = mcp("--allow-write")) {
            c.initialize();
            assertThat(c.err()).contains("device 1009 analog-value,2 without a priority");
            Map<String, Object> r = c.call("write", Map.of("device", "1009", "object", "av:2", "value", "7"));
            assertThat(r).as(String.valueOf(r)).containsEntry("isError", false);
            assertThat(device.get(av2, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(7f));

            r = c.call("write", Map.of("device", "1009", "object", "av:2", "value", "8", "priority", 8L));
            assertThat(text(r)).contains("exit code 5", "write it without a priority", "Nothing was sent");
            r = c.call("relinquish", Map.of("device", "1009", "object", "av:2", "priority", 8L));
            assertThat(r).containsEntry("isError", true);
            r = c.call("write", Map.of("device", "1009", "object", "av:3", "value", "8"));
            assertThat(text(r)).contains("exit code 5", "the device did not say that it has none");
            assertThat(device.get(av3, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(5f));

            r = c.call("write", Map.of("device", "6001", "object", "bo:1", "value", "active"));
            assertThat(text(r)).as("commandable: never slot 16").contains("exit code 5", "has a priority array");
            r = c.call("write", Map.of("device", "6001", "object", "ao:1", "value", "42"));
            assertThat(text(r)).as("never the default of the site").contains("exit code 5", "give a priority");
            assertThat(presentValue()).doesNotContain("42");
        }
        assertThat(audit()).singleElement().asString().contains("\"priority\":null", "\"via\":\"mcp\"");
    }

    @Test
    void anEditOfTheProfileAppliesToTheNextCall() throws Exception {
        try (McpTestClient c = mcp("--allow-write")) {
            c.initialize();
            profile(PROFILE.replace("ao:1", "ao:2"));
            Map<String, Object> r = c.call("write", write(42, 8));
            assertThat(text(r)).contains("analog-output,1 is not in its mcp.writable list");
            profile("read-only: true\n" + PROFILE);
            r = c.call("write", write(42, 8));
            assertThat(text(r)).contains("refused: read-only");
        }
        assertThat(audit()).isEmpty();
    }

    @Test
    void aLegacyClientAsksThePersonWithAnElicitation() throws Exception {
        try (McpTestClient c = mcp("--allow-write", "--validate-each-write")) {
            c.initialize(Map.of("elicitation", Map.of()));
            assertThat(c.err()).contains("the person confirms each write");

            c.send(Map.of("jsonrpc", "2.0", "id", 50, "method", "tools/call", "params",
                    Map.of("name", "write", "arguments", write(42, 8))));
            Map<String, Object> ask = c.next();
            assertThat(ask).containsEntry("method", "elicitation/create");
            Map<String, Object> params = map(ask.get("params"));
            assertThat(params).containsEntry("mode", "form");
            assertThat((String) params.get("message")).contains("An AI agent asks to change a BACnet device: write "
                    + "42 to analog-output,1 present-value at priority 8 on device 6001");
            assertThat(map(map(map(params.get("requestedSchema")).get("properties")).get("confirm")))
                    .containsEntry("type", "boolean").containsEntry("default", false);
            assertThat(presentValue()).doesNotContain("42");
            c.send(Map.of("jsonrpc", "2.0", "id", ask.get("id"), "result",
                    Map.of("action", "accept", "content", Map.of("confirm", true))));
            Map<String, Object> answer = c.next();
            assertThat(answer.get("id")).isEqualTo(50L);
            assertThat(map(answer.get("result"))).containsEntry("isError", false);
            assertThat(presentValue()).contains("42");

            for (Map<String, Object> no : List.<Map<String, Object>>of(Map.of("action", "decline"),
                    Map.of("action", "accept", "content", Map.of("confirm", false)))) {
                c.send(Map.of("jsonrpc", "2.0", "id", 51, "method", "tools/call", "params",
                        Map.of("name", "write", "arguments", write(44, 8))));
                ask = c.next();
                c.send(Map.of("jsonrpc", "2.0", "id", ask.get("id"), "result", no));
                answer = c.next();
                assertThat(text(map(answer.get("result")))).contains("exit code 5", "not confirmed");
            }
            assertThat(presentValue()).contains("42").doesNotContain("44");
        }
        assertThat(audit()).hasSize(1);
    }

    @Test
    void aClientThatCannotAskCannotWrite() throws Exception {
        try (McpTestClient c = mcp("--allow-write", "--validate-each-write")) {
            c.initialize();
            Map<String, Object> r = c.call("write", write(42, 8));
            assertThat(r).containsEntry("isError", true);
            assertThat(text(r)).contains("this client cannot ask: it declares no elicitation in form mode");
        }
        assertThat(presentValue()).doesNotContain("42");
        assertThat(audit()).isEmpty();
    }

    private static Map<String, Object> modernCall(Map<String, Object> arguments, Object state, Object responses) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("_meta", MODERN_META);
        p.put("name", "write");
        p.put("arguments", arguments);
        if (state != null) {
            p.put("requestState", state);
        }
        if (responses != null) {
            p.put("inputResponses", responses);
        }
        return p;
    }

    private static final Map<String, Object> YES = Map.of("confirm", Map.of("action", "accept", "content",
            Map.of("confirm", true)));

    @Test
    void aModernClientGetsAnInputRequiredResultAndRetries() throws Exception {
        try (McpTestClient c = mcp("--allow-write", "--validate-each-write")) {
            Map<String, Object> first = c.result("tools/call", modernCall(write(42, 8), null, null));
            assertThat(first).containsEntry("resultType", "input_required");
            String state = (String) first.get("requestState");
            assertThat(state).matches("[0-9a-f]{32}");
            Map<String, Object> request = map(map(first.get("inputRequests")).get("confirm"));
            assertThat(request).containsEntry("method", "elicitation/create");
            assertThat((String) map(request.get("params")).get("message")).contains("write 42 to analog-output,1");
            assertThat(presentValue()).doesNotContain("42");

            Map<String, Object> again = c.result("tools/call", modernCall(write(42, 8), state, null));
            assertThat(again).containsEntry("resultType", "input_required");
            assertThat(again.get("requestState")).isNotEqualTo(state);
            Map<String, Object> other = c.result("tools/call", modernCall(write(43, 8), again.get("requestState"),
                    YES));
            assertThat(text(other)).contains("not those of the call that the person was asked to confirm");

            first = c.result("tools/call", modernCall(write(42, 8), null, null));
            state = (String) first.get("requestState");
            Map<String, Object> done = c.result("tools/call", modernCall(write(42, 8), state, YES));
            assertThat(done).as(String.valueOf(done)).containsEntry("resultType", "complete")
                    .containsEntry("isError", false);
            assertThat(presentValue()).contains("42");
            Map<String, Object> replay = c.result("tools/call", modernCall(write(42, 8), state, YES));
            assertThat(text(replay)).contains("the confirmation is unknown, used or expired");

            first = c.result("tools/call", modernCall(write(44, 8), null, null));
            Map<String, Object> no = c.result("tools/call", modernCall(write(44, 8), first.get("requestState"),
                    Map.of("confirm", Map.of("action", "decline"))));
            assertThat(text(no)).contains("not confirmed: the person did not accept the change");
            assertThat(presentValue()).doesNotContain("44");
        }
        assertThat(audit()).hasSize(1);
    }

    @Test
    void aPlanThatChangedAfterTheQuestionIsNotSent() throws Exception {
        try (McpTestClient c = mcp("--allow-write", "--validate-each-write")) {
            Map<String, Object> first = c.result("tools/call", modernCall(write(42, 8), null, null));
            CliRun other = site.run("--yes", "write", "6001", "ao:1", "17", "--priority", "10");
            assertThat(other.code()).as(other.err()).isZero();
            Map<String, Object> r = c.result("tools/call", modernCall(write(42, 8), first.get("requestState"), YES));
            assertThat(r).containsEntry("isError", true);
            assertThat(text(r)).contains("not the one that the person confirmed");
        }
        assertThat(presentValue()).contains("17").doesNotContain("42");
        assertThat(audit()).hasSize(1).allMatch(l -> l.contains("\"via\":\"cli\""));
    }

    @Test
    void anAgentHostRunsOnlyTheWritesOfTheList() {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(new String[] {"--site", "plant", "--timeout", "500ms", "--retries", "0", "time-sync",
            "6001"}, new PrintWriter(out, true), new PrintWriter(err, true), false,
                site.host().forAgent("mcp", q -> Optional.of(true)));
        assertThat(code).isEqualTo(5);
        assertThat(err.toString()).contains("an agent cannot run 'time-sync'");
        code = Main.run(new String[] {"--yes", "--timeout", "500ms", "--retries", "0", "write", "6001", "ao:1",
            "42", "--priority", "8"}, new PrintWriter(out, true), new PrintWriter(err, true), false,
                site.host().forAgent("mcp", q -> Optional.empty()));
        assertThat(code).isEqualTo(5);
        assertThat(err.toString()).contains("an agent writes only with a site profile");
        code = Main.run(new String[] {"--yes", "--site", "plant", "--timeout", "500ms", "--retries", "0", "write",
            "6001", "ao:1", "42", "--priority", "8"}, new PrintWriter(out, true), new PrintWriter(err, true), false,
                site.host().forAgent("mcp", q -> Optional.empty()));
        assertThat(code).isEqualTo(5);
        assertThat(err.toString()).contains("refused: nobody confirmed the change");
        assertThat(Json.write(Map.of("x", presentValue()), false)).doesNotContain("42");
    }
}
