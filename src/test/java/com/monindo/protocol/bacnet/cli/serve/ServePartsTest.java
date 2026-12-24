package com.monindo.protocol.bacnet.cli.serve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.http.HttpFetch;
import com.monindo.protocol.bacnet.cli.http.MetricsEndpoint;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Parse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The parts of {@code serve}: values, JSON pointers, programs, files, HTTP, metrics and the file watch. */
class ServePartsTest {

    private static final Shape ANALOG = new Shape(new ObjectIdentifier(ObjectType.ANALOG_INPUT, 1), true, false,
            false, List.of(), Optional.empty(), Optional.empty());
    private static final Shape BINARY = new Shape(new ObjectIdentifier(ObjectType.BINARY_INPUT, 1), false, true,
            false, List.of(), Optional.of("Open"), Optional.of("Closed"));
    private static final Shape MULTI = new Shape(new ObjectIdentifier(ObjectType.MULTI_STATE_INPUT, 1), false, false,
            true, List.of("Off", "Heat", "Cool"), Optional.empty(), Optional.empty());
    private static final ServeConfig.Bounds BOUNDS = new ServeConfig.Bounds(2, 1024, 10, 2048);

    @TempDir
    Path dir;
    private HttpServer http;
    private String base;

    @BeforeEach
    void startAnHttpServer() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body = switch (path) {
                case "/weather" -> "{\"current\":{\"temperature\":12.5,\"wind\":[3,4]}}".getBytes(StandardCharsets.UTF_8);
                case "/plain" -> "17".getBytes(StandardCharsets.UTF_8);
                case "/big" -> new byte[4096];
                case "/broken" -> "{".getBytes(StandardCharsets.UTF_8);
                default -> null;
            };
            if (path.equals("/slow")) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                body = "1".getBytes(StandardCharsets.UTF_8);
            }
            if (path.equals("/redirect")) {
                exchange.getResponseHeaders().set("Location", "/plain");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
                return;
            }
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        http.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        http.start();
        base = "http://127.0.0.1:" + http.getAddress().getPort();
    }

    @AfterEach
    void stopTheHttpServer() {
        http.stop(0);
    }

    @Test
    void theTextOfASourceBecomesAValue() {
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, " 21.5\n", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Real(21.5f)));
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, "215", 0.1, -1).value()).hasValueSatisfying(v ->
                assertThat(((BACnetValue.Real) v).value()).isCloseTo(20.5f, org.assertj.core.data.Offset.offset(1e-4f)));
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, "", 1, 0).why()).isEqualTo("the output is empty");
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, "1\n2", 1, 0).why()).contains("more than one line");
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, "warm", 1, 0).why()).isEqualTo("the output is not a number");
        assertThat(PointValues.read(ANALOG, Parse.NUMBER, "1e300", 1, 0).why()).contains("does not fit a REAL");
        assertThat(PointValues.read(BINARY, Parse.BOOLEAN, "on", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Enumerated(1)));
        assertThat(PointValues.read(BINARY, Parse.BOOLEAN, "FALSE", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Enumerated(0)));
        assertThat(PointValues.read(BINARY, Parse.BOOLEAN, "perhaps", 1, 0).failed()).isTrue();
        assertThat(PointValues.read(BINARY, Parse.STATE, "open", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Enumerated(1)));
        assertThat(PointValues.read(BINARY, Parse.STATE, "Closed", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Enumerated(0)));
        assertThat(PointValues.read(BINARY, Parse.STATE, "ajar", 1, 0).why()).contains("not a state");
        assertThat(PointValues.read(BINARY, Parse.NUMBER, "2", 1, 0).why()).contains("0 or 1");
        assertThat(PointValues.read(MULTI, Parse.STATE, "Cool", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Unsigned(3)));
        assertThat(PointValues.read(MULTI, Parse.STATE, "heat", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Unsigned(2)));
        assertThat(PointValues.read(MULTI, Parse.STATE, "2", 1, 0)).isEqualTo(Reading.of(new BACnetValue.Unsigned(2)));
        assertThat(PointValues.read(MULTI, Parse.NUMBER, "4", 1, 0).why()).contains("from 1 to 3");
        assertThat(PointValues.read(MULTI, Parse.NUMBER, "1.5", 1, 0).failed()).isTrue();
        assertThat(PointValues.read(ANALOG, Parse.STATE, "x", 1, 0).why()).isEqualTo("the output is not a number");
    }

    @Test
    void aJsonOutputCarriesAValueAndAReliability() {
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{\"value\": 3}", 2, 1)).isEqualTo(
                Reading.of(new BACnetValue.Real(7)));
        Reading over = PointValues.read(ANALOG, Parse.JSON, "{\"value\": 3, \"reliability\": \"over-range\"}", 1, 0);
        assertThat(over.reliability()).isEqualTo(Reading.OVER_RANGE);
        assertThat(over.value()).contains(new BACnetValue.Real(3));
        assertThat(over.why()).isEqualTo("the source reports over-range");
        Reading lost = PointValues.read(ANALOG, Parse.JSON, "{\"reliability\": 12}", 1, 0);
        assertThat(lost.failed()).isTrue();
        assertThat(lost.reliability()).isEqualTo(Reading.COMMUNICATION_FAILURE);
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{\"reliability\": \"bad\"}", 1, 0).why())
                .contains("not a known name");
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{\"reliability\": true}", 1, 0).failed()).isTrue();
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{}", 1, 0).why()).isEqualTo("the JSON object has no value");
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{\"value\": [1]}", 1, 0).failed()).isTrue();
        assertThat(PointValues.read(ANALOG, Parse.JSON, "{\"value\": \"x\", \"reliability\": 2}", 1, 0).failed())
                .isTrue();
        assertThat(PointValues.read(ANALOG, Parse.JSON, "nope", 1, 0).why()).isEqualTo("the output is not JSON");
        assertThat(PointValues.read(ANALOG, Parse.JSON, "123456789012345678901234567890", 1, 0).failed()).isFalse();
        assertThat(PointValues.read(ANALOG, Parse.JSON, "null", 1, 0).failed()).isTrue();
        assertThat(PointValues.read(BINARY, Parse.JSON, "true", 1, 0)).isEqualTo(
                Reading.of(new BACnetValue.Enumerated(1)));
        assertThat(PointValues.read(MULTI, Parse.JSON, "\"Off\"", 1, 0)).isEqualTo(
                Reading.of(new BACnetValue.Unsigned(1)));
        assertThat(PointValues.read(MULTI, Parse.JSON, "\" \"", 1, 0).why()).isEqualTo("the value is empty");
        assertThat(PointValues.name(9999)).isEqualTo("9999");
    }

    @Test
    void theValuesOfTheFileFollowTheObjectType() {
        assertThat(PointValues.of(ANALOG, "1.5")).contains(new BACnetValue.Real(1.5f));
        assertThat(PointValues.of(ANALOG, "1e40")).isEmpty();
        assertThat(PointValues.of(BINARY, "Open")).contains(new BACnetValue.Enumerated(1));
        assertThat(PointValues.of(BINARY, "inactive")).contains(new BACnetValue.Enumerated(0));
        assertThat(PointValues.of(MULTI, "0")).isEmpty();
        assertThat(PointValues.of(MULTI, "cool")).contains(new BACnetValue.Unsigned(3));
        assertThat(PointValues.of(MULTI, "Warm")).isEmpty();
        assertThat(Sampler.text(new BACnetValue.Enumerated(1))).isEqualTo("active");
        assertThat(Sampler.text(new BACnetValue.Enumerated(0))).isEqualTo("inactive");
        assertThat(Sampler.text(new BACnetValue.Enumerated(5))).isEqualTo("5");
        assertThat(Sampler.text(new BACnetValue.Unsigned(2))).isEqualTo("2");
        assertThat(Sampler.text(new BACnetValue.Real(1.5f))).isEqualTo("1.5");
        assertThat(Sampler.text(BACnetValue.Null.INSTANCE)).isEqualTo("null");
        assertThat(Sampler.text(BACnetValue.CharacterString.of("x"))).isNotEmpty();
    }

    @Test
    void aJsonPointerFollowsRfc6901() {
        Map<String, Object> doc = Map.of("a/b", 1L, "m~n", 2L, "list", List.of(10L, 20L), "x", Map.of("y", true));
        assertThat(JsonPointer.valid("")).isTrue();
        assertThat(JsonPointer.valid("/a~1b")).isTrue();
        assertThat(JsonPointer.valid("a")).isFalse();
        assertThat(JsonPointer.valid("/a~")).isFalse();
        assertThat(JsonPointer.get(doc, "")).contains(doc);
        assertThat(JsonPointer.get(doc, "/a~1b")).contains(1L);
        assertThat(JsonPointer.get(doc, "/m~0n")).contains(2L);
        assertThat(JsonPointer.get(doc, "/list/1")).contains(20L);
        assertThat(JsonPointer.get(doc, "/list/2")).isEmpty();
        assertThat(JsonPointer.get(doc, "/list/01")).isEmpty();
        assertThat(JsonPointer.get(doc, "/list/-")).isEmpty();
        assertThat(JsonPointer.get(doc, "/x/y")).contains(true);
        assertThat(JsonPointer.get(doc, "/x/y/z")).isEmpty();
        assertThat(JsonPointer.get(doc, "/none")).isEmpty();
        assertThat(JsonPointer.get(null, "")).isEmpty();
    }

    private Path script(String name, String body) throws IOException {
        assumeFalse(System.getProperty("os.name", "").startsWith("Windows"), "the scripts are POSIX shell");
        Path p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"));
        return p;
    }

    @Test
    void aProgramRunsWithoutAShellAndWithinItsLimits() throws Exception {
        Path env = script("env.sh", "echo \"$PATH|$SECRET|$BACNET_OBJECT|$1\"; cat");
        Scripts.Result r = Scripts.run(List.of(env.toString(), "a b"), Map.of("PATH", "/usr/bin:/bin",
                "BACNET_OBJECT", "analog-input,1"), "input".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(5),
                1024);
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).isEqualTo("/usr/bin:/bin||analog-input,1|a b\ninput");
        Scripts.Result fail = Scripts.run(List.of(script("fail.sh", "echo 'first line' >&2; echo two >&2; exit 4")
                .toString()), Map.of(), new byte[0], Duration.ofSeconds(5), 1024);
        assertThat(fail.ok()).isFalse();
        assertThat(fail.why(Duration.ofSeconds(5), 1024)).isEqualTo("the program ended with status 4: first line");
        Scripts.Result noError = Scripts.run(List.of(script("quiet.sh", "exit 1").toString()), Map.of(), new byte[0],
                Duration.ofSeconds(5), 1024);
        assertThat(noError.why(Duration.ofSeconds(5), 1024)).isEqualTo("the program ended with status 1");
        long start = System.nanoTime();
        Scripts.Result slow = Scripts.run(List.of(script("slow.sh", "sleep 30 & sleep 30").toString()), Map.of(),
                new byte[0], Duration.ofMillis(300), 1024);
        assertThat(slow.timedOut()).isTrue();
        assertThat(slow.why(Duration.ofMillis(300), 1024)).contains("did not finish in 300ms");
        assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(10));
        Scripts.Result big = Scripts.run(List.of(script("big.sh", "yes x").toString()), Map.of(), new byte[0],
                Duration.ofSeconds(5), 1024);
        assertThat(big.overLimit()).isTrue();
        assertThat(big.output()).hasSize(1024);
        assertThat(big.why(Duration.ofSeconds(5), 1024)).contains("more than 1024 bytes");
        Scripts.Result none = Scripts.run(List.of(dir.resolve("none").toString()), Map.of(), new byte[0],
                Duration.ofSeconds(5), 1024);
        assertThat(none.failure()).isNotEmpty();
        assertThat(none.why(Duration.ofSeconds(5), 1024)).startsWith("the program cannot start");
        Scripts.Result longError = Scripts.run(List.of(script("long.sh", "printf '%0300d' 0 >&2; exit 2")
                .toString()), Map.of(), new byte[0], Duration.ofSeconds(5), 1024);
        assertThat(longError.error()).endsWith("...").hasSize(203);
    }

    @Test
    void aProgramThatWritesMuchOnStandardErrorEnds() throws Exception {
        Path noisy = script("noisy.sh", "echo first >&2; head -c 300000 /dev/zero >&2; echo 21.5");
        Scripts.Result r = Scripts.run(List.of(noisy.toString()), Map.of("PATH", "/usr/bin:/bin"), new byte[0],
                Duration.ofSeconds(5), 1024);
        assertThat(r.timedOut()).isFalse();
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).isEqualTo("21.5\n");
        assertThat(r.error()).isEqualTo("first");
    }

    @Test
    void aClientThatStopsInItsRequestDoesNotBlockTheMetrics() throws Exception {
        try (MetricsEndpoint m = MetricsEndpoint.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                List.of(), () -> "up 1\n"); java.net.Socket stalled = new java.net.Socket()) {
            stalled.connect(m.address());
            stalled.getOutputStream().write("GET /metr".getBytes(StandardCharsets.US_ASCII));
            stalled.setSoTimeout(9_000);
            Thread.sleep(200); // the endpoint reads the stalled request first
            for (int i = 0; i < 2; i++) {
                try (java.net.Socket s = new java.net.Socket()) {
                    s.connect(m.address());
                    s.setSoTimeout(9_000);
                    s.getOutputStream().write("GET /metrics HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
                    assertThat(new String(s.getInputStream().readAllBytes(), StandardCharsets.US_ASCII))
                            .startsWith("HTTP/1.1 200").endsWith("up 1\n");
                }
            }
        }
    }

    @Test
    void anInterruptedRunKillsTheProgram() throws Exception {
        Path slow = script("slow.sh", "sleep 30");
        CountDownLatch done = new CountDownLatch(1);
        Thread t = Thread.ofVirtual().start(() -> {
            try {
                Scripts.run(List.of(slow.toString()), Map.of(), new byte[0], Duration.ofSeconds(30), 1024);
            } catch (InterruptedException e) {
                done.countDown();
            }
        });
        Thread.sleep(300);
        t.interrupt();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void theSamplerMapsEachFailureToAReliability() throws Exception {
        Sampler sampler = new Sampler(BOUNDS, Map.of("PATH", "/usr/bin:/bin", "HOME", "/home/x", "SECRET", "s"),
                new HttpFetch(Duration.ofSeconds(2)));
        assertThat(sampler.environment(Map.of("BACNET_X", "1"))).containsOnlyKeys("PATH", "HOME", "BACNET_X");
        Path ok = script("ok.sh", "echo \"$BACNET_DEVICE $BACNET_OBJECT\" >&2; echo 21.5");
        Path slow = script("slow.sh", "sleep 5");
        Files.writeString(dir.resolve("level.txt"), "42\n");
        Files.write(dir.resolve("big.txt"), new byte[2000]);
        ServeConfig config = ServeConfigReader.parse("""
                device: {instance: 7, name: D}
                objects:
                  - {id: "analog-input,1", name: A, source: {exec: [%s]}}
                  - {id: "analog-input,2", name: B, source: {exec: [%s], timeout: 200ms}}
                  - {id: "analog-input,3", name: C, source: {file: level.txt}}
                  - {id: "analog-input,4", name: D, source: {file: none.txt}}
                  - {id: "analog-input,5", name: E, source: {file: big.txt}}
                  - {id: "analog-input,6", name: F, source: {http: "%s/weather", json-pointer: /current/temperature}}
                  - {id: "analog-input,7", name: G, source: {http: "%s/plain"}}
                  - {id: "analog-input,8", name: H, source: {http: "%s/missing"}}
                  - {id: "analog-input,9", name: I, source: {http: "%s/big"}}
                  - {id: "analog-input,10", name: J, source: {http: "%s/weather", json-pointer: /current/wind}}
                  - {id: "analog-input,11", name: K, source: {http: "%s/weather", json-pointer: /nothing}}
                  - {id: "analog-input,12", name: L, source: {http: "%s/broken", json-pointer: /a}}
                  - {id: "analog-input,13", name: M, source: {http: "%s/slow", timeout: 300ms}}
                  - {id: "analog-input,14", name: N, source: {http: "http://127.0.0.1:1/x"}}
                  - {id: "analog-input,15", name: O, source: {http: "%s/redirect"}}
                  - {id: "analog-input,16", name: P, source: {stdin: true}}
                """.formatted(ok, slow, base, base, base, base, base, base, base, base, base), dir.resolve("s.yaml"));
        ServeConfig.Device d = config.devices().get(0);
        List<Optional<Reading>> r = new java.util.ArrayList<>();
        for (ServeConfig.Point p : d.objects()) {
            r.add(sampler.sample(d, p));
        }
        assertThat(r.get(0)).contains(Reading.of(new BACnetValue.Real(21.5f)));
        assertThat(r.get(1).orElseThrow().reliability()).isEqualTo(Reading.COMMUNICATION_FAILURE);
        assertThat(r.get(2)).contains(Reading.of(new BACnetValue.Real(42)));
        assertThat(r.get(3).orElseThrow().why()).isEqualTo("the file does not exist");
        assertThat(r.get(4).orElseThrow().why()).contains("longer than 1024 bytes");
        assertThat(r.get(5)).contains(Reading.of(new BACnetValue.Real(12.5f)));
        assertThat(r.get(6)).contains(Reading.of(new BACnetValue.Real(17)));
        assertThat(r.get(7).orElseThrow().why()).isEqualTo("HTTP status 404");
        assertThat(r.get(7).orElseThrow().reliability()).isEqualTo(Reading.COMMUNICATION_FAILURE);
        assertThat(r.get(8).orElseThrow().why()).contains("longer than 2048 bytes");
        assertThat(r.get(9).orElseThrow().failed()).isTrue();
        assertThat(r.get(10).orElseThrow().why()).contains("no value at the JSON pointer");
        assertThat(r.get(11).orElseThrow().why()).isEqualTo("the answer is not JSON");
        assertThat(r.get(12).orElseThrow().why()).startsWith("no answer in");
        assertThat(r.get(13).orElseThrow().why()).startsWith("no answer:");
        assertThat(r.get(14).orElseThrow().why()).as("a redirect is not followed").isEqualTo("HTTP status 302");
        assertThat(r.get(15)).isEmpty();
        ServeConfig.Point dir1 = ServeConfigReader.parse("device: {instance: 7, name: D}\nobjects:\n"
                + "  - {id: \"analog-input,1\", name: A, source: {file: .}}\n", dir.resolve("t.yaml"))
                .devices().get(0).objects().get(0);
        assertThat(sampler.sample(d, dir1).orElseThrow().why()).isEqualTo("the file cannot be read");
    }

    @Test
    void theCheckRunsEachSourceOnce() throws Exception {
        Path ok = script("ok.sh", "echo 5");
        ServeConfig config = ServeConfigReader.parse("""
                device: {instance: 7, name: D}
                objects:
                  - {id: "analog-input,1", name: A, source: {exec: [%s]}}
                  - {id: "analog-input,2", name: B, source: {generator: walk}}
                  - {id: "analog-value,1", name: C}
                """.formatted(ok), dir.resolve("s.yaml"));
        List<ServeCheck.Row> rows = ServeCheck.run(config, Map.of());
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).value()).contains(new BACnetValue.Real(5));
        assertThat(rows.get(0).reliability()).contains("no-fault-detected");
        assertThat(rows.get(0).fault()).isFalse();
        assertThat(rows.get(1).reading()).isEmpty();
        assertThat(rows.get(1).reliability()).isEmpty();
        assertThat(rows.get(1).why()).isEmpty();
    }

    @Test
    void theHttpClientCutsALongAnswer() throws Exception {
        HttpFetch fetch = new HttpFetch(Duration.ofSeconds(2));
        HttpFetch.Answer big = fetch.get(URI.create(base + "/big"), Duration.ofSeconds(5), 100);
        assertThat(big.overLimit()).isTrue();
        assertThat(big.ok()).isFalse();
        assertThat(big.body()).hasSize(100);
        HttpFetch.Answer plain = fetch.get(URI.create(base + "/plain"), Duration.ofSeconds(5), 100);
        assertThat(plain.ok()).isTrue();
        assertThat(plain.text()).isEqualTo("17");
        assertThat(fetch.get(URI.create("file:///etc/hosts"), Duration.ofSeconds(1), 100).failure())
                .isEqualTo("not a valid address");
    }

    @Test
    void theMetricsEndpointAnswersGetOfMetricsOnly() throws Exception {
        try (MetricsEndpoint m = MetricsEndpoint.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                List.of(), () -> "bacnet_serve_up 1\n")) {
            HttpClient client = HttpClient.newHttpClient();
            String at = "http://127.0.0.1:" + m.address().getPort();
            HttpResponse<String> get = client.send(HttpRequest.newBuilder(URI.create(at + "/metrics")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(get.statusCode()).isEqualTo(200);
            assertThat(get.body()).isEqualTo("bacnet_serve_up 1\n");
            assertThat(get.headers().firstValue("Content-Type")).contains(MetricsEndpoint.CONTENT_TYPE);
            HttpResponse<String> head = client.send(HttpRequest.newBuilder(URI.create(at + "/metrics"))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(head.statusCode()).isEqualTo(200);
            assertThat(client.send(HttpRequest.newBuilder(URI.create(at + "/other")).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
            HttpResponse<String> post = client.send(HttpRequest.newBuilder(URI.create(at + "/metrics"))
                    .POST(HttpRequest.BodyPublishers.ofString("x")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(post.statusCode()).isEqualTo(405);
            assertThat(post.headers().firstValue("Allow")).contains("GET, HEAD");
        }
    }

    @Test
    void theWatchCallsTheActionAfterAChange() throws Exception {
        Path file = dir.resolve("serve.yaml");
        Files.writeString(file, "a");
        CountDownLatch changed = new CountDownLatch(1);
        try (ConfigWatch w = ConfigWatch.start(file, changed::countDown)) {
            Files.writeString(dir.resolve("other.yaml"), "x");
            Thread.sleep(100);
            Files.writeString(file, "b");
            assertThat(changed.await(30, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void metricNamesAreSnakeCase() {
        assertThat(Serve.snake("requestsServed")).isEqualTo("requests_served");
        assertThat(Serve.snake("iAmSent")).isEqualTo("i_am_sent");
    }
}
