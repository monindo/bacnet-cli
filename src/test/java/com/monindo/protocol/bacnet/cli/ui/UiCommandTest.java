package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet ui}: the session, the checks of each request, the reads and the confirmed writes. */
class UiCommandTest {

    @TempDir
    Path dir;

    private TestSite site;
    private TestSite.Running ui;
    private int port;
    private String token;
    private String cookie;

    private record Response(int status, Map<String, String> headers, String body) {

        Map<String, Object> json() {
            try {
                return JsonReader.readObject(body);
            } catch (Exception e) {
                throw new AssertionError("not JSON: " + status + " " + body, e);
            }
        }
    }

    @BeforeEach
    void create() throws Exception {
        site = new TestSite(dir.resolve("site"));
    }

    @AfterEach
    void stop() throws Exception {
        if (ui != null) {
            ui.interrupt();
            ui.end();
        }
        site.close();
    }

    private void start(String... options) throws Exception {
        List<String> args = new java.util.ArrayList<>(List.of(options));
        args.add("ui");
        ui = site.start(args.toArray(String[]::new));
        assertThat(ui.waitFor("token=")).as(ui.out().toString()).isTrue();
        URI url = URI.create(ui.out().toString().strip().lines().findFirst().orElseThrow());
        assertThat(url.getHost()).isEqualTo("127.0.0.1");
        port = url.getPort();
        token = url.getQuery().substring("token=".length());
        Response open = http("GET", "/?token=" + token, Map.of(), null);
        assertThat(open.status()).isEqualTo(303);
        assertThat(open.headers().get("set-cookie")).startsWith(UiServer.COOKIE + "=" + token)
                .contains("HttpOnly").contains("SameSite=Strict");
        cookie = UiServer.COOKIE + "=" + token;
    }

    private Response http(String method, String path, Map<String, String> headers, String body) throws IOException {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(30_000);
            byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Host", "127.0.0.1:" + port);
            h.put("Connection", "close");
            h.putAll(headers);
            if (body != null) {
                h.put("Content-Length", Integer.toString(b.length));
            }
            StringBuilder req = new StringBuilder(method + " " + path + " HTTP/1.1\r\n");
            h.forEach((k, v) -> req.append(k).append(": ").append(v).append("\r\n"));
            req.append("\r\n");
            OutputStream out = s.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.write(b);
            out.flush();
            String all = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int end = all.indexOf("\r\n\r\n");
            String[] lines = all.substring(0, end).split("\r\n");
            Map<String, String> got = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                got.put(lines[i].substring(0, c).toLowerCase(Locale.ROOT), lines[i].substring(c + 1).strip());
            }
            return new Response(Integer.parseInt(lines[0].split(" ")[1]), got, all.substring(end + 4));
        }
    }

    private Map<String, String> session() {
        return Map.of("Cookie", cookie, "Origin", "http://127.0.0.1:" + port, "Content-Type", "application/json",
                "Sec-Fetch-Site", "same-origin");
    }

    private Response api(String path, Map<String, Object> body) throws IOException {
        return http("POST", path, session(), Json.write(body, false));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private String presentValue() {
        CliRun r = site.run("read", "6001", "ao:1");
        assertThat(r.code()).as(r.err()).isZero();
        return r.out().strip();
    }

    private List<String> audit() throws IOException {
        Path f = site.state().resolve("audit.jsonl");
        return Files.exists(f) ? Files.readAllLines(f) : List.of();
    }

    @Test
    void theAddressOpensASessionAndThePageReads() throws Exception {
        start();
        Response page = http("GET", "/", Map.of("Cookie", cookie), null);
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.headers().get("content-security-policy")).contains("default-src 'none'")
                .contains("script-src 'self'").contains("frame-ancestors 'none'");
        assertThat(page.headers()).containsEntry("x-frame-options", "DENY").containsEntry("cache-control", "no-store")
                .doesNotContainKey("access-control-allow-origin");
        assertThat(page.body()).contains("<script src=\"/app.js\" defer></script>");
        assertThat(http("GET", "/app.js", Map.of("Cookie", cookie), null).headers().get("content-type"))
                .startsWith("text/javascript");
        Map<String, Object> info = JsonReader.readObject(http("GET", "/api/info", Map.of("Cookie", cookie), null)
                .body());
        assertThat(info.get("readOnly")).isNull();

        Response objects = api("/api/call", Map.of("tool", "list_objects", "arguments",
                Map.of("device", "6001", "values", true)));
        assertThat(objects.status()).isEqualTo(200);
        Map<String, Object> result = map(objects.json().get("result"));
        assertThat(objects.json().get("code")).isEqualTo(0L);
        assertThat(result.get("schema")).isEqualTo("bacnet-cli/objects/1");
        assertThat((List<?>) result.get("objects")).anyMatch(o -> map(o).get("object").equals("analog-output,1"));

        Response priority = api("/api/call", Map.of("tool", "priority", "arguments",
                Map.of("device", "6001", "object", "ao:1")));
        assertThat(map(priority.json().get("result")).get("schema")).isEqualTo("bacnet-cli/priority/1");
    }

    @Test
    void requestsWithoutTheSessionOrFromAnotherSiteAreRefused() throws Exception {
        start();
        assertThat(http("GET", "/", Map.of(), null).status()).isEqualTo(401);
        assertThat(http("GET", "/?token=" + "0".repeat(64), Map.of(), null).status()).isEqualTo(401);
        assertThat(http("GET", "/", Map.of("Cookie", UiServer.COOKIE + "=" + "0".repeat(64)), null).status())
                .isEqualTo(401);
        assertThat(http("GET", "/", Map.of("Cookie", cookie, "Host", "attacker.example:" + port), null).status())
                .as("DNS rebinding").isEqualTo(421);
        String read = Json.write(Map.of("tool", "read", "arguments", Map.of("device", "6001", "object", "ao:1")),
                false);
        Map<String, String> other = new LinkedHashMap<>(session());
        other.put("Origin", "http://attacker.example");
        assertThat(http("POST", "/api/call", other, read).status()).isEqualTo(403);
        Map<String, String> noOrigin = new LinkedHashMap<>(session());
        noOrigin.remove("Origin");
        assertThat(http("POST", "/api/call", noOrigin, read).status()).isEqualTo(403);
        Map<String, String> crossSite = new LinkedHashMap<>(session());
        crossSite.put("Sec-Fetch-Site", "cross-site");
        assertThat(http("POST", "/api/call", crossSite, read).status()).isEqualTo(403);
        Map<String, String> form = new LinkedHashMap<>(session());
        form.put("Content-Type", "text/plain");
        assertThat(http("POST", "/api/call", form, read).status()).as("no simple request").isEqualTo(415);
        assertThat(http("POST", "/api/call", session(), "x".repeat(UiServer.MAX_BODY + 1)).status())
                .isEqualTo(413);
        assertThat(http("PUT", "/api/call", session(), read).status()).isEqualTo(405);
        assertThat(http("GET", "/../pom.xml", Map.of("Cookie", cookie), null).status()).isEqualTo(404);
        assertThat(api("/api/call", Map.of("tool", "write", "arguments", Map.of("device", "6001", "object", "ao:1",
                "value", "42", "priority", 8))).status()).as("no write without a plan").isEqualTo(400);
        assertThat(api("/api/plan", Map.of("tool", "read", "arguments", Map.of("device", "6001", "object",
                "ao:1"))).status()).isEqualTo(400);
        assertThat(api("/api/call", Map.of("tool", "read", "arguments", Map.of("device", "6001", "object", "ao:1",
                "extra", "--yes"))).status()).isEqualTo(400);
        assertThat(audit()).isEmpty();
    }

    @Test
    void aChangeIsSentOnlyAfterItsConfirmation() throws Exception {
        start();
        String before = presentValue();
        Response plan = api("/api/plan", Map.of("tool", "write", "arguments", Map.of("device", "6001", "object",
                "ao:1", "value", "42", "priority", 8)));
        Map<String, Object> p = plan.json();
        assertThat(p.get("question")).asString().contains("write 42 to analog-output,1 present-value at priority 8")
                .contains("value before");
        assertThat(presentValue()).as("the plan sends nothing").isEqualTo(before);
        assertThat(audit()).isEmpty();

        Map<String, Object> sent = api("/api/send", Map.of("plan", p.get("plan"))).json();
        assertThat(sent.get("code")).as(String.valueOf(sent.get("error"))).isEqualTo(0L);
        assertThat(presentValue()).contains("42");
        assertThat(audit()).hasSize(1).allMatch(l -> l.contains("\"via\":\"ui\""));
        assertThat(api("/api/send", Map.of("plan", p.get("plan"))).status()).as("a plan is used once")
                .isEqualTo(410);

        Map<String, Object> relinquish = api("/api/plan", Map.of("tool", "relinquish", "arguments",
                Map.of("device", "6001", "object", "ao:1", "priority", 8))).json();
        assertThat(relinquish.get("question")).asString().contains("relinquish analog-output,1 present-value at "
                + "priority 8");
        String cancelled = (String) relinquish.get("plan");
        assertThat(api("/api/cancel", Map.of("plan", cancelled)).status()).isEqualTo(200);
        assertThat(api("/api/send", Map.of("plan", cancelled)).status()).isEqualTo(410);
        assertThat(presentValue()).contains("42");
    }

    @Test
    void aChangeIsNotSentWhenTheDeviceChangedAfterThePlan() throws Exception {
        start();
        Map<String, Object> p = api("/api/plan", Map.of("tool", "write", "arguments", Map.of("device", "6001",
                "object", "ao:1", "value", "42", "priority", 8))).json();
        CliRun other = site.run("--yes", "write", "6001", "ao:1", "17", "--priority", "7");
        assertThat(other.code()).as(other.err()).isZero();
        Map<String, Object> sent = api("/api/send", Map.of("plan", p.get("plan"))).json();
        assertThat(sent.get("error")).asString().startsWith("not sent: the change is not the one that you "
                + "confirmed");
        assertThat(presentValue()).contains("17");
        assertThat(audit()).hasSize(1).allMatch(l -> l.contains("\"via\":\"cli\""));
    }

    @Test
    void aReadOnlyProfileRefusesEveryChange() throws Exception {
        Files.writeString(site.sites().resolve("plant.yaml"), "read-only: true\n");
        start("--site", "plant");
        Map<String, Object> info = JsonReader.readObject(http("GET", "/api/info", Map.of("Cookie", cookie), null)
                .body());
        assertThat(info.get("site")).isEqualTo("plant");
        assertThat(info.get("readOnly")).asString().isNotBlank();
        Map<String, Object> plan = api("/api/plan", Map.of("tool", "write", "arguments", Map.of("device", "6001",
                "object", "ao:1", "value", "42", "priority", 8))).json();
        assertThat(plan).doesNotContainKey("plan");
        assertThat(plan.get("code")).isNotEqualTo(0L);
        assertThat(plan.get("error")).asString().contains("refused");
    }

    @Test
    void theExplorerListensOnALoopbackAddressOnly() {
        CliRun remote = site.run("ui", "--listen", "192.0.2.1:8080");
        assertThat(remote.code()).isEqualTo(2);
        assertThat(remote.err()).contains("loopback address only").contains("SSH tunnel");
        assertThat(site.run("--yes", "ui").code()).isEqualTo(2);
        assertThat(site.run("ui", "--duration", "0s").code()).isEqualTo(2);
    }
}
