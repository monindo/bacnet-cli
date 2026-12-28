package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.mcp.McpTools;
import com.monindo.protocol.bacnet.server.DeviceControlPolicy;
import com.monindo.protocol.bacnet.server.AlarmAcknowledgementPolicy;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.DatagramSocket;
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

    /** Starts a job. */
    private String job(String operation, Map<String, Object> arguments) throws IOException {
        Response r = api("/api/jobs", Map.of("operation", operation, "arguments", arguments));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return (String) r.json().get("id");
    }

    private Response get(String path) throws IOException {
        return http("GET", path, Map.of("Cookie", cookie, "Sec-Fetch-Site", "same-origin"), null);
    }

    private Map<String, Object> state(String job) throws IOException {
        return ((List<?>) get("/api/jobs").json().get("jobs")).stream().map(UiCommandTest::map)
                .filter(j -> j.get("id").equals(job)).findFirst().orElseThrow();
    }

    private Map<String, Object> ended(String job) throws Exception {
        for (int i = 0; i < 500; i++) {
            Map<String, Object> s = state(job);
            if (s.get("ended") != null) {
                return s;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the job does not end: " + state(job));
    }

    /** Runs a job that must succeed, and gives its result. */
    private Response read(String operation, Map<String, Object> arguments) throws Exception {
        String id = job(operation, arguments);
        assertThat(ended(id)).containsEntry("code", 0L).containsEntry("state", "done");
        return get("/api/result/" + id);
    }

    /** Reads the event stream until a text comes. */
    private String events(long after, String until) throws IOException {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(15_000);
            s.getOutputStream().write(("GET /api/events?after=" + after + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nCookie: " + cookie + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            StringBuilder sb = new StringBuilder();
            byte[] b = new byte[4096];
            long end = System.nanoTime() + 15_000_000_000L; // the comments of a silent stream never end
            while (sb.indexOf(until) < 0 && System.nanoTime() < end) {
                int n = s.getInputStream().read(b);
                if (n < 0) {
                    break;
                }
                sb.append(new String(b, 0, n, StandardCharsets.UTF_8));
            }
            return sb.toString();
        }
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
        assertThat(page.body()).contains("<script type=\"module\" src=\"/app.js\"></script>");
        assertThat(http("GET", "/app.js", Map.of("Cookie", cookie), null).headers().get("content-type"))
                .startsWith("text/javascript");
        Map<String, Object> info = JsonReader.readObject(http("GET", "/api/info", Map.of("Cookie", cookie), null)
                .body());
        assertThat(info.get("readOnly")).isNull();

        Response objects = read("objects", Map.of("device", "6001", "values", true));
        assertThat(objects.status()).isEqualTo(200);
        Map<String, Object> result = objects.json();
        assertThat(result.get("schema")).isEqualTo("bacnet-cli/objects/1");
        assertThat((List<?>) result.get("objects")).anyMatch(o -> map(o).get("object").equals("analog-output,1"));

        Response priority = read("priority", Map.of("device", "6001", "object", "ao:1"));
        assertThat(priority.json().get("schema")).isEqualTo("bacnet-cli/priority/1");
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
        String read = Json.write(Map.of("operation", "read", "arguments", Map.of("device", "6001", "object", "ao:1")),
                false);
        Map<String, String> other = new LinkedHashMap<>(session());
        other.put("Origin", "http://attacker.example");
        assertThat(http("POST", "/api/jobs", other, read).status()).isEqualTo(403);
        Map<String, String> noOrigin = new LinkedHashMap<>(session());
        noOrigin.remove("Origin");
        assertThat(http("POST", "/api/jobs", noOrigin, read).status()).isEqualTo(403);
        Map<String, String> crossSite = new LinkedHashMap<>(session());
        crossSite.put("Sec-Fetch-Site", "cross-site");
        assertThat(http("POST", "/api/jobs", crossSite, read).status()).isEqualTo(403);
        Map<String, String> form = new LinkedHashMap<>(session());
        form.put("Content-Type", "text/plain");
        assertThat(http("POST", "/api/jobs", form, read).status()).as("no simple request").isEqualTo(415);
        assertThat(http("POST", "/api/jobs", session(), "x".repeat(UiServer.MAX_BODY + 1)).status())
                .isEqualTo(413);
        assertThat(http("PUT", "/api/jobs", session(), read).status()).isEqualTo(405);
        assertThat(http("GET", "/../pom.xml", Map.of("Cookie", cookie), null).status()).isEqualTo(404);
        assertThat(api("/api/jobs", Map.of("operation", "write", "arguments", Map.of("device", "6001", "object", "ao:1",
                "value", "42", "priority", 8))).status()).as("no write without a plan").isEqualTo(400);
        assertThat(api("/api/plan", Map.of("operation", "read", "arguments", Map.of("device", "6001", "object",
                "ao:1"))).status()).isEqualTo(400);
        assertThat(api("/api/jobs", Map.of("operation", "read", "arguments", Map.of("device", "6001", "object", "ao:1",
                "extra", "--yes"))).status()).isEqualTo(400);
        assertThat(audit()).isEmpty();
    }

    @Test
    void aChangeIsSentOnlyAfterItsConfirmation() throws Exception {
        start();
        String before = presentValue();
        Response plan = api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001", "object",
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

        Map<String, Object> relinquish = api("/api/plan", Map.of("operation", "relinquish", "arguments",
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
        Map<String, Object> p = api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001",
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
    void anAlarmIsAcknowledgedAfterItsConfirmation() throws Exception {
        List<String> who = new java.util.concurrent.CopyOnWriteArrayList<>();
        site.addDevice(6050, (byte) 50, "Alarm device", b -> b.alarmAcknowledgementPolicy(
                AlarmAcknowledgementPolicy.allowAll()).alarmAcknowledgementListener(a -> who.add(a.toString())),
                LocalObject.notificationClass(1, "Class").ackRequired(EventTransitions.ALL).build(),
                LocalObject.eventLog(1, "Events").build(),
                LocalObject.analogValue(1, "Level").presentValue(99f).eventReporting(LocalObject.EventReporting.alarm(1,
                        EventType.OUT_OF_RANGE, 5)).outOfRange(new LocalObject.OutOfRange(80, 0, 1, true, true, 0))
                        .build());
        start();
        String alarms = "";
        for (int i = 0; i < 50 && !alarms.contains("high-limit"); i++) {
            Thread.sleep(100);
            alarms = read("alarms", Map.of("devices", List.of("6050"))).body();
        }
        assertThat(alarms).contains("high-limit", "to-offnormal");
        assertThat(read("event-log", Map.of("device", "6050", "object", "event-log,1", "last", 50)).status())
                .isEqualTo(200);
        assertThat(read("recipients-show", Map.of("device", "6050", "object", "nc:1")).status()).isEqualTo(200);
        assertThat(read("enrollments", Map.of("device", "6050")).status()).isEqualTo(200);
        Map<String, Object> arguments = Map.of("device", "6050", "object", "analog-value,1", "transition",
                "to-offnormal", "source", "Operator 7");
        assertThat(api("/api/jobs", Map.of("operation", "ack", "arguments", arguments)).status())
                .as("not a tool that reads").isEqualTo(400);
        Map<String, Object> plan = api("/api/plan", Map.of("operation", "ack", "arguments", arguments)).json();
        assertThat(plan.get("question")).asString().contains("acknowledge to-offnormal (high-limit) of "
                + "analog-value,1");
        assertThat(who).isEmpty();
        Map<String, Object> sent = api("/api/send", Map.of("plan", plan.get("plan"))).json();
        assertThat(sent.get("code")).as(String.valueOf(sent.get("error"))).isEqualTo(0L);
        for (int i = 0; i < 50 && who.isEmpty(); i++) { // the listener runs after the answer
            Thread.sleep(20);
        }
        assertThat(who).singleElement().asString().contains("Operator 7");
        assertThat(audit()).hasSize(1).allMatch(l -> l.contains("\"via\":\"ui\""));
        assertThat(McpTools.find("acknowledge", true)).as("not a tool for an agent").isEmpty();
    }

    @Test
    void aReadOnlyProfileRefusesEveryChange() throws Exception {
        Files.writeString(site.sites().resolve("plant.yaml"), "read-only: true\n");
        start("--site", "plant");
        Map<String, Object> info = JsonReader.readObject(http("GET", "/api/info", Map.of("Cookie", cookie), null)
                .body());
        assertThat(info.get("site")).isEqualTo("plant");
        assertThat(info.get("options")).asString().contains("--site=plant");
        assertThat(info.get("readOnly")).asString().isNotBlank();
        Map<String, Object> plan = api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001",
                "object", "ao:1", "value", "42", "priority", 8))).json();
        assertThat(plan).doesNotContainKey("plan");
        assertThat(plan.get("code")).isNotEqualTo(0L);
        assertThat(plan.get("error")).asString().contains("refused");
        String restart = job("reinit", Map.of("device", "6001", "state", "warmstart"));
        assertThat(ended(restart).get("code")).as("a job asks nothing and sends nothing").isNotIn(0L, null);
        assertThat(String.valueOf(events(0, "\"end\""))).doesNotContain("\"ask\"");
    }

    @Test
    void aServiceCannotTakeThePortOfThePage() throws Exception {
        site.realNetwork();
        int free;
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            free = s.getLocalPort();
        }
        start("--bind", "127.0.0.1", "--port", String.valueOf(free), "--broadcast", "127.0.0.1");
        for (String bind : List.of("127.0.0.1", "0.0.0.0")) {
            Map<String, Object> r = api("/api/jobs", Map.of("operation", "bbmd-run", "arguments", Map.of("bind", bind,
                    "port", free))).json();
            assertThat(r.get("error")).as(bind).asString().contains("the page itself uses port " + free);
        }
    }

    @Test
    void eachLoadOfThePageHasItsOwnNonce() throws Exception {
        start();
        List<String> nonces = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Response page = get("/");
            String csp = page.headers().get("content-security-policy");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("style-src 'self' 'nonce-([A-Za-z0-9+/=]{24})'")
                    .matcher(csp);
            assertThat(m.find()).as(csp).isTrue();
            nonces.add(m.group(1));
            assertThat(csp).contains("script-src 'self';").doesNotContain("unsafe");
            assertThat(page.body()).contains("content=\"" + m.group(1) + "\"").doesNotContain("@NONCE@");
        }
        assertThat(nonces.get(0)).isNotEqualTo(nonces.get(1));
        assertThat(get("/app.js").headers().get("content-security-policy")).doesNotContain("nonce");
        Response none = http("GET", "/", Map.of(), null);
        assertThat(none.body()).contains("Monindo").doesNotContain("src=", "href=", "@NONCE@");
    }

    @Test
    void theEventsOfTheJobsComeInOrderAndAgainAfterAReconnection() throws Exception {
        start();
        String id = job("read", Map.of("device", "6001", "object", "ao:1"));
        ended(id);
        String all = events(0, "\"type\":\"end\"");
        assertThat(all).contains("text/event-stream", "id: 1\n", "\"type\":\"start\"", "read 6001 ao:1\"");
        long last = (Long) get("/api/jobs").json().get("lastEvent");
        String tail = events(last - 1, "\"type\":\"end\"");
        assertThat(tail).contains("id: " + last + "\n").doesNotContain("\"type\":\"start\"");
        assertThat(get("/api/events").status()).isEqualTo(400);
        assertThat(get("/api/events?after=x").status()).isEqualTo(400);
        assertThat(http("GET", "/api/jobs", Map.of("Cookie", cookie, "Sec-Fetch-Site", "cross-site"), null).status())
                .isEqualTo(403);
        assertThat(http("GET", "/api/events?after=0", Map.of(), null).status()).isEqualTo(401);
        assertThat(get("/api/result/999").status()).isEqualTo(404);
    }

    @Test
    void aJobStopsWhenThePersonAsksAndTheOthersGoOn() throws Exception {
        start();
        String slow = job("discover", Map.of("wait", "30s"));
        assertThat(state(slow)).containsEntry("state", "running");
        assertThat(read("read", Map.of("device", "6001", "object", "ao:1")).body()).contains("analog-output,1");
        long begin = System.nanoTime();
        assertThat(api("/api/stop", Map.of("job", slow)).json()).containsEntry("stopping", true);
        assertThat(ended(slow)).containsEntry("state", "stopped");
        assertThat(System.nanoTime() - begin).isLessThan(5_000_000_000L);
        assertThat(api("/api/stop", Map.of("job", slow)).json()).containsEntry("stopping", false);
        assertThat(read("read", Map.of("device", "6001", "object", "ao:1")).status()).as("the client still works")
                .isEqualTo(200);
    }

    @Test
    void eightJobsRunAtTheSameTimeOnOneClient() throws Exception {
        start();
        List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < Jobs.MAX_RUNNING; i++) {
            ids.add(job("discover", Map.of("wait", "2s")));
        }
        Response over = api("/api/jobs", Map.of("operation", "objects", "arguments", Map.of("device", "6001")));
        assertThat(over.status()).isEqualTo(429);
        for (String id : ids) {
            assertThat(ended(id)).containsEntry("code", 0L);
            assertThat(get("/api/result/" + id).body()).contains("6001");
        }
        ids.clear();
        for (int i = 0; i < Jobs.MAX_RUNNING; i++) {
            ids.add(job("objects", Map.of("device", "6001", "values", true)));
        }
        for (String id : ids) {
            assertThat(ended(id)).containsEntry("code", 0L);
        }
    }

    @Test
    void aChangeWhileAnotherCommandUsesTheDeviceStillGoesToTheSameDevice() throws Exception {
        start();
        String slow = job("discover", Map.of("wait", "3s"));
        Map<String, Object> p = api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001",
                "object", "ao:1", "value", "42", "priority", 8))).json();
        assertThat(api("/api/send", Map.of("plan", p.get("plan"))).json().get("code")).isEqualTo(0L);
        assertThat(presentValue()).contains("42");
        assertThat(ended(slow)).containsEntry("code", 0L);
    }

    @Test
    void theExplorerListensOnALoopbackAddressOnly() {
        CliRun remote = site.run("ui", "--listen", "192.0.2.1:8080");
        assertThat(remote.code()).isEqualTo(2);
        assertThat(remote.err()).contains("loopback address only").contains("SSH tunnel");
        assertThat(site.run("--yes", "ui").code()).isEqualTo(2);
        assertThat(site.run("ui", "--duration", "0s").code()).isEqualTo(2);
    }

    /** Runs a job that asks, until its first question. */
    private Map<String, Object> asked(String job) throws Exception {
        for (int i = 0; i < 500; i++) {
            Response r = get("/api/ask/" + job);
            if (r.status() == 200) {
                return r.json();
            }
            assertThat(state(job).get("ended")).as(events(0, "\"type\":\"end\"")).isNull();
            Thread.sleep(20);
        }
        throw new AssertionError("the job asks nothing: " + state(job));
    }

    private Response octets(String method, String path, String body) throws IOException {
        Map<String, String> h = new LinkedHashMap<>(session());
        h.put("Content-Type", "application/octet-stream");
        return http(method, path, h, body);
    }

    private String upload(String name, String content) throws IOException {
        Response r = octets("PUT", "/api/files/" + name, content);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return (String) r.json().get("file");
    }

    @Test
    void theFilesOfAJobAreDownloadsAndCanBeUsedAgain() throws Exception {
        start();
        String first = job("snapshot", Map.of("devices", List.of("6001")));
        Map<String, Object> end = ended(first);
        assertThat(end).containsEntry("code", 0L);
        assertThat(String.valueOf(end.get("files"))).contains("name=snapshot.json");
        Response file = get("/api/files/" + first + "/0");
        assertThat(file.headers()).containsEntry("content-type", "application/octet-stream")
                .containsEntry("content-disposition", "attachment; filename=\"snapshot.json\"")
                .containsEntry("content-security-policy", "default-src 'none'; sandbox")
                .containsEntry("x-content-type-options", "nosniff");
        assertThat(file.body()).contains("analog-output,1");
        assertThat(get("/api/files/" + first + "/1").status()).isEqualTo(404);
        assertThat(get("/api/files/" + first + "/..").status()).isEqualTo(404);
        Response csv = get("/api/result/" + first + "?download");
        assertThat(csv.headers().get("content-disposition")).contains("snapshot-" + first + ".json");
        String uploaded = upload("before.json", file.body());
        Response diff = read("diff", Map.of("before", uploaded, "after", "j:" + first + "/snapshot.json"));
        assertThat(diff.json().get("schema")).asString().startsWith("bacnet-cli/diff/");
        assertThat(api("/api/jobs", Map.of("operation", "diff", "arguments", Map.of("before", "/etc/passwd", "after",
                "u:99"))).status()).isEqualTo(400);
        for (String bad : List.of("..", "a%2Fb", "%00", ".x", "a%0Ab")) {
            assertThat(octets("PUT", "/api/files/" + bad, "x").status()).as(bad).isNotEqualTo(200);
        }
        assertThat(http("PUT", "/api/files/a.txt", session(), "x").status()).isEqualTo(415);
        Path files = site.state().resolve("ui");
        assertThat(files).isNotEmptyDirectory();
        ui.interrupt();
        ui.end();
        ui = null;
        try (var left = Files.list(files)) {
            assertThat(left.filter(p -> p.getFileName().toString().startsWith("session-"))).isEmpty();
        }
    }

    @Test
    void aChangeWithAPasswordAsksForTheNameThenForThePassword() throws Exception {
        site.addDevice(6060, (byte) 60, "Guarded", b -> b.deviceControlPolicy(DeviceControlPolicy.allowAll())
                .deviceControlPassword("secret-7".toCharArray()));
        start();
        String id = job("dcc", Map.of("device", "6060", "state", "disable-initiation", "duration", 1));
        Map<String, Object> q = asked(id);
        assertThat(q).containsEntry("kind", "confirm").containsEntry("type", "6060").containsEntry("total", 1L);
        assertThat(String.valueOf(q.get("requests"))).contains("device-communication-control", "device=6060");
        Map<String, Object> answer = new LinkedHashMap<>(Map.of("job", id, "ask", q.get("ask"), "yes", true));
        assertThat(api("/api/answer", answer).status()).as("without the name").isEqualTo(400);
        answer.put("typed", "6060");
        assertThat(api("/api/answer", answer).status()).isEqualTo(200);
        Map<String, Object> p = q;
        for (int i = 0; i < 200 && !"password".equals(p.get("kind")); i++) {
            Thread.sleep(10);
            Response r = get("/api/ask/" + id);
            p = r.status() == 200 ? r.json() : p;
        }
        assertThat(p).containsEntry("kind", "password");
        String at = "/api/password/" + id + "/" + p.get("ask");
        assertThat(octets("POST", at, "x".repeat(81)).status()).isEqualTo(400);
        assertThat(octets("POST", "/api/password/" + id + "/999", "x").status()).isEqualTo(410);
        assertThat(octets("POST", at, "secret-7").status()).isEqualTo(200);
        assertThat(ended(id)).as(events(0, "\"type\":\"end\"")).containsEntry("code", 0L);
        assertThat(events(0, "\"type\":\"end\"")).doesNotContain("secret-7");
        assertThat(audit()).hasSize(1).noneMatch(l -> l.contains("secret-7"));
        String no = job("dcc", Map.of("device", "6060", "state", "disable-initiation", "duration", 1));
        api("/api/answer", Map.of("job", no, "ask", asked(no).get("ask"), "yes", false));
        assertThat(ended(no).get("code")).isNotEqualTo(0L);
        assertThat(audit()).hasSize(1);
    }

    @Test
    void aRequestToEveryDeviceNeedsTheWords() throws Exception {
        start();
        Map<String, Object> plan = api("/api/plan", Map.of("operation", "who-am-i", "arguments", Map.of("vendor", 999,
                "model", "M", "serial", "1"))).json();
        assertThat(plan).containsEntry("type", "every device");
        assertThat(api("/api/send", Map.of("plan", plan.get("plan"))).status()).isEqualTo(400);
        assertThat(api("/api/send", Map.of("plan", plan.get("plan"), "typed", "every device")).json())
                .containsEntry("code", 0L);
        assertThat(api("/api/send", Map.of("plan", plan.get("plan"), "typed", "every device")).status())
                .isEqualTo(410);
    }

    @Test
    void thePlanIsDataAndTheFileOfAChangeIsAnUpload() throws Exception {
        start();
        Map<String, Object> plan = api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001",
                "object", "ao:1", "value", "42", "priority", 8))).json();
        Map<String, Object> request = map(((List<?>) plan.get("requests")).get(0));
        assertThat(request).containsEntry("device", 6001L).containsEntry("priority", 8L).containsKeys("before",
                "after", "address", "text");
        assertThat(request.get("target")).asString().contains("analog-output,1");
        String props = upload("props.yaml", "description: made here\n");
        Map<String, Object> create = api("/api/plan", Map.of("operation", "create", "arguments", Map.of("device", "6001",
                "type", "analog-value", "props", props))).json();
        assertThat(create.get("command")).asString().contains("--props=props.yaml");
        assertThat(String.valueOf(create)).doesNotContain(site.state().toString());
    }

    @Test
    void theSettingsChangeTheNextCommands() throws Exception {
        start();
        read("read", Map.of("device", "6001", "object", "ao:1"));
        assertThat(api("/api/settings", Map.of("timeout", "1ms")).status()).isEqualTo(400);
        assertThat(api("/api/settings", Map.of("retries", 11)).status()).isEqualTo(400);
        assertThat(api("/api/settings", Map.of("timeout", "2s", "retries", 1, "verbose", true)).status()).isEqualTo(200);
        String id = job("read", Map.of("device", "6001", "object", "ao:1"));
        assertThat(ended(id)).containsEntry("code", 0L);
        assertThat(state(id).get("command")).asString().contains("--timeout=2s --retries=1 --verbose");
        String slow = job("discover", Map.of("wait", "30s"));
        Thread.sleep(200);
        assertThat(api("/api/settings", Map.of("timeout", "3s")).status()).isEqualTo(409);
        assertThat(api("/api/settings", Map.of("timeout", "2s", "retries", 1)).status()).as("the same client")
                .isEqualTo(200);
        api("/api/stop", Map.of("job", slow));
        ended(slow);
        assertThat(map(get("/api/info").json().get("settings"))).containsEntry("timeout", "2s")
                .containsEntry("verbose", false);
    }

    @Test
    void theSiteOfTheStartStaysWhenTheDefaultChanges() throws Exception {
        start();
        String add = job("site-add", Map.of("name", "other", "bind", "192.0.2.9", "readOnly", true));
        assertThat(ended(add)).containsEntry("code", 0L);
        assertThat(state(add).get("command")).asString().endsWith("site add --bind=192.0.2.9 --read-only other");
        assertThat(ended(job("site-use", Map.of("name", "other")))).containsEntry("code", 0L);
        assertThat(read("read", Map.of("device", "6001", "object", "ao:1")).body()).contains("analog-output,1");
        assertThat(api("/api/plan", Map.of("operation", "write", "arguments", Map.of("device", "6001", "object", "ao:1",
                "value", "42", "priority", 8))).json()).containsKey("plan");
    }

    @Test
    void certificatesStayOnTheComputer() throws Exception {
        site.realNetwork();
        start("--bind", "127.0.0.1", "--port", "0", "--broadcast", "127.0.0.1");
        String id = job("sc-cert", Map.of("set", "bench", "names", List.of("hub=127.0.0.1", "node")));
        assertThat(ended(id)).containsEntry("code", 0L);
        assertThat(String.valueOf(ended(id).get("files"))).isEqualTo("[]");
        Map<String, Object> info = get("/api/info").json();
        assertThat(String.valueOf(info.get("kept"))).contains("name=bench", "hub-key.pem").doesNotContain("BEGIN");
        String hub = job("sc-hub", Map.of("certificate", "k:sc/bench/hub.pem", "key", "k:sc/bench/hub-key.pem", "ca",
                List.of("k:sc/bench/ca.pem"), "listen", "127.0.0.1:0"));
        assertThat(events(0, "\\\"event\\\":\\\"started\\\"")).contains("wss://127.0.0.1:");
        api("/api/stop", Map.of("job", hub));
        assertThat(ended(hub)).containsEntry("state", "stopped").containsEntry("code", 0L);
        assertThat(get("/api/result/" + hub).body()).contains("\"stopped\"");
    }

    @Test
    void onlyTheConfigurationsOfTheStartAreRun() throws Exception {
        Path file = Files.writeString(dir.resolve("serve.yaml"), "devices: 5\n");
        ui = null;
        List<String> args = List.of("ui", "--serve-config", file.toString());
        ui = site.start(args.toArray(String[]::new));
        assertThat(ui.waitFor("token=")).isTrue();
        URI url = URI.create(ui.out().toString().strip().lines().findFirst().orElseThrow());
        port = url.getPort();
        cookie = UiServer.COOKIE + "=" + url.getQuery().substring("token=".length());
        assertThat(get("/api/info").json().get("configurations")).isEqualTo(List.of(file.toString()));
        assertThat(ended(job("serve-check", Map.of("configuration", 0))).get("code")).isNotEqualTo(0L);
        for (Object other : List.of(1, "u:1", file.toString())) {
            assertThat(api("/api/jobs", Map.of("operation", "serve", "arguments", Map.of("configuration", other)))
                    .status()).as(String.valueOf(other)).isEqualTo(400);
        }
        Map<String, Object> table = get("/api/operations").json();
        assertThat(map(table.get("write")).get("mode")).isEqualTo("change");
        assertThat(String.valueOf(map(table.get("watch")).get("args"))).contains("--poll");
    }
}
