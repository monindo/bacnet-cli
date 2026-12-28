package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** {@code bacnet checkout}: the plan, the run, the reports, and the relinquish at the end. */
class CheckoutCommandTest {

    private static final String PLAN = """
            defaults: { priority: 8, settle: 2s, tolerance: 0.5 }
            points:
              - name: "Valve <one> & two"
                command: { device: 6001, object: "analog-output,1", value: 50 }
                expect:  { device: 6001, object: analog-output:1, value: 50.2 }
              - command: { device: 6001, object: multi-state-value:1, value: Manual, priority: 12 }
                expect:  { value: Manual }
              - command: { device: 6001, object: binary-output:1, value: active }
                expect:  { device: 6001, object: analog-input:1, value: 30 }
                settle: 1s
              - read:    { device: 6001, object: analog-input:1 }
                expect:  { min: 5, max: 40 }
              - command: { device: 6001, object: analog-input:1, value: 3 }
            """;

    @TempDir
    Path dir;

    private TestSite site;
    private Path plan;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir.resolve("site"));
        plan = dir.resolve("plan.yaml");
        Files.writeString(plan, PLAN);
    }

    @AfterEach
    void stop() {
        site.close();
    }

    @Test
    void aPlanRunsWritesItsReportsAndLeavesNoSlotOccupied() throws Exception {
        Path html = dir.resolve("report.html");
        Path junit = dir.resolve("junit.xml");
        CliRun r = site.run("--yes", "checkout", plan.toString(), "--report", html.toString(), "--junit",
                junit.toString());
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/checkout/1").containsEntry("passed", 3L)
                .containsEntry("failed", 1L).containsEntry("errors", 1L).containsEntry("notRun", 0L);
        List<?> points = (List<?>) doc.get("points");
        assertThat(points).extracting(p -> (Object) ((Map<?, ?>) p).get("status")).containsExactly("pass", "pass", "fail",
                "pass", "error");
        assertThat(((Map<?, ?>) points.get(2)).get("detail")).isEqualTo("expected 30 ± 0.5, read 21.5");
        assertThat(((Map<?, ?>) points.get(4)).get("detail")).asString().startsWith("the command failed: ");
        assertThat((List<?>) doc.get("relinquished")).hasSize(3).allSatisfy(x -> assertThat(((Map<?, ?>) x)
                .get("error")).isNull());
        for (String object : List.of("analog-output,1", "multi-state-value,1", "binary-output,1")) {
            CliRun p = site.run("priority", "6001", object);
            assertThat(p.out()).as(object).doesNotContain("\"value\": {");
        }
        assertThat(site.server().presentValue(new com.monindo.protocol.bacnet.ObjectIdentifier(
                ObjectType.ANALOG_OUTPUT, 1))).isEqualTo(new BACnetValue.Real(0f));
        String page = Files.readString(html);
        assertThat(page).contains("Valve &lt;one&gt; &amp; two", "3 passed, 1 failed, 1 errors, 0 not run",
                "Content-Security-Policy", "<strong>Monindo</strong> bacnet", "<footer>Monindo bacnet ")
                .doesNotContain("<one>", "<script");
        Document xml = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(Files.readAllBytes(junit)));
        Element suite = xml.getDocumentElement();
        assertThat(suite.getTagName()).isEqualTo("testsuite");
        assertThat(suite.getAttribute("tests")).isEqualTo("6");
        assertThat(suite.getAttribute("failures")).isEqualTo("1");
        assertThat(suite.getAttribute("errors")).isEqualTo("1");
        assertThat(xml.getElementsByTagName("failure").item(0).getAttributes().getNamedItem("message")
                .getNodeValue()).isEqualTo("expected 30 ± 0.5, read 21.5");
        assertThat(site.run("--yes", "checkout", plan.toString(), "--report", html.toString()).code()).isEqualTo(2);
        CliRun log = site.run("audit", "log", "--last", "20");
        assertThat(log.out()).contains("\"command\": \"checkout\"");
        CliRun table = site.onTerminal("--yes", "checkout", plan.toString());
        assertThat(table.out()).contains("POINT", "3 passed, 1 failed, 1 errors, 0 not run; 3 commands relinquished");
    }

    @Test
    void ctrlCRelinquishesWhatWasCommanded() throws Exception {
        Path wait = dir.resolve("wait.yaml");
        Files.writeString(wait, """
                points:
                  - command: { device: 6001, object: analog-output:1, value: 50 }
                    expect:  { device: 6001, object: analog-input:1, value: 99 }
                    settle: 30s
                  - read:    { device: 6001, object: analog-input:1 }
                    expect:  { min: 5, max: 40 }
                """);
        TestSite.Running run = site.start("--yes", "checkout", wait.toString());
        com.monindo.protocol.bacnet.ObjectIdentifier ao = new com.monindo.protocol.bacnet.ObjectIdentifier(
                ObjectType.ANALOG_OUTPUT, 1);
        long end = System.nanoTime() + 10_000_000_000L;
        while (!site.server().presentValue(ao).equals(new BACnetValue.Real(50f)) && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        assertThat(site.server().presentValue(ao)).isEqualTo(new BACnetValue.Real(50f));
        long t0 = System.nanoTime();
        run.interrupt();
        CliRun r = run.end();
        assertThat(System.nanoTime() - t0).isLessThan(10_000_000_000L);
        assertThat(r.code()).as(r.err()).isEqualTo(6);
        assertThat(r.err()).contains("stopped: relinquishing the commands of the checkout");
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("failed", 1L).containsEntry("notRun", 1L);
        assertThat(site.server().presentValue(ao)).as(r.out() + r.err()).isEqualTo(new BACnetValue.Real(0f));
    }

    @Test
    void aDryRunSendsNothingAndTheGateApplies() throws Exception {
        CliRun dry = site.onTerminal("--dry-run", "checkout", plan.toString());
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("dry run, not sent: point 1: Valve <one> & two: command analog-output,1 of "
                + "device 6001 = 50 at priority 8, expect analog-output,1 of device 6001 50.2 ± 0.5",
                "point 4: read analog-input,1 of device 6001, expect 5 to 40", "dry run: then relinquish the 4 commands");
        assertThat(site.run("checkout", plan.toString()).code()).isEqualTo(5);
        assertThat(site.run("--read-only", "--yes", "checkout", plan.toString()).code()).isEqualTo(5);
        assertThat(site.run("--yes", "checkout", plan.toString(), "--force").code()).isEqualTo(2);
        Files.writeString(plan, "site: plant-a\n" + PLAN);
        CliRun other = site.run("--yes", "checkout", plan.toString());
        assertThat(other.code()).isEqualTo(2);
        assertThat(other.err()).contains("the plan is for the site 'plant-a': give --site plant-a");
    }

    @Test
    void aPlanThatIsNotValidIsAUsageError() throws Exception {
        for (String text : List.of("points: []", "points:\n  - read: { device: 1, object: ai:1 }\n",
                "points:\n  - command: { device: 1, object: ai:1 }\n",
                "points:\n  - command: { device: 1, object: ao:1, value: 1 }\n    read: { device: 1, object: ai:1 }\n",
                "points:\n  - read: { device: 1, object: ai:1, value: 3 }\n    expect: { min: 1 }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 3, max: 1 }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { value: 1, min: 1 }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1, tolerance: 1 }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: x }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { property: units, value: 1 }\n",
                "points:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1 }\n    settle: 3s\n",
                "points:\n  - read: { device: 1 }\n    expect: { min: 1 }\n",
                "defaults: { settle: 2h }\npoints:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1 }\n",
                "defaults: { tolerance: -1 }\npoints:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1 }\n",
                "defaults: { priority: 17 }\npoints:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1 }\n",
                "other: 1\npoints:\n  - read: { device: 1, object: ai:1 }\n    expect: { min: 1 }\n")) {
            Files.writeString(plan, text);
            CliRun r = site.run("--yes", "checkout", plan.toString());
            assertThat(r.code()).as(text + r.err()).isEqualTo(2);
            assertThat(r.err()).as(text).contains("plan.yaml");
        }
        Files.writeString(plan, "points:\n  - command: { device: 6001, object: No such point, value: 1 }\n");
        CliRun r = site.run("--yes", "checkout", plan.toString());
        assertThat(r.code()).as(r.err()).isEqualTo(3);
        assertThat(r.err()).contains("point 1 (").contains("plan.yaml:2:", "has no object named 'No such point'");
        Files.writeString(plan, "points:\n  - command: { device: 6001, object: analog-output:9, value: 1 }\n");
        r = site.run("--yes", "checkout", plan.toString());
        assertThat(r.code()).isEqualTo(6);
        assertThat(r.out()).contains("\"the command failed: object:unknown-object\"", "\"relinquished\": []");
        assertThat(site.run("--yes", "checkout", dir.resolve("none.yaml").toString()).code()).isEqualTo(2);
        Files.writeString(plan, "points:\n  - read: { device: 6001, object: analog-input,1 }\n    expect: { min: 1 }\n");
        assertThat(site.run("--yes", "checkout", plan.toString()).err()).contains("plan.yaml:2:",
                "inside { } a comma separates the keys: write the object as analog-output:1");
    }

    @Test
    void anExpectationComparesNumbersTextsAndStates() {
        CheckoutPlan.Expect five = new CheckoutPlan.Expect(Optional.empty(), Optional.of("5"), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.of(1));
        assertThat(CheckoutCommand.check(five, ObjectType.ANALOG_INPUT, new BACnetValue.Real(5.9f), List.of()))
                .isEmpty();
        assertThat(CheckoutCommand.check(five, ObjectType.ANALOG_INPUT, new BACnetValue.Real(6.2f), List.of()))
                .contains("expected 5 ± 1, read 6.2");
        CheckoutPlan.Expect active = new CheckoutPlan.Expect(Optional.empty(), Optional.of("Active"),
                OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty());
        assertThat(CheckoutCommand.check(active, ObjectType.BINARY_INPUT, new BACnetValue.Enumerated(1), List.of()))
                .isEmpty();
        assertThat(CheckoutCommand.check(active, ObjectType.BINARY_INPUT, new BACnetValue.Enumerated(0), List.of()))
                .contains("expected Active, read inactive");
        CheckoutPlan.Expect auto = new CheckoutPlan.Expect(Optional.empty(), Optional.of("auto"),
                OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty());
        assertThat(CheckoutCommand.check(auto, ObjectType.MULTI_STATE_INPUT, new BACnetValue.Unsigned(2),
                List.of("Off", "Auto"))).isEmpty();
        CheckoutPlan.Expect range = new CheckoutPlan.Expect(Optional.empty(), Optional.empty(),
                OptionalDouble.of(1), OptionalDouble.empty(), OptionalDouble.empty());
        assertThat(CheckoutCommand.check(range, ObjectType.ANALOG_INPUT, new BACnetValue.Real(0.5f), List.of()))
                .contains("expected 1 to +inf, read 0.5");
        assertThat(CheckoutCommand.check(range, ObjectType.ANALOG_INPUT, BACnetValue.CharacterString.of("x"),
                List.of())).contains("expected a number, read x");
        assertThat(CheckoutReport.x("a\u0001<\"'&>")).isEqualTo("a?&lt;&quot;&apos;&amp;&gt;");
        assertThat(new String(CheckoutReport.x("\uD83D\uDE00").getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8)).isEqualTo("\uD83D\uDE00");
    }
}
