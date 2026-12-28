package com.monindo.protocol.bacnet.cli.ui;

import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Threads;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.Confirmer;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Writer;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The HTTP server of {@code bacnet ui}: the page of the explorer and its API, on a loopback address only.
 *
 * <p>Each request needs the session cookie, which the address with the token of the start sets. The server refuses a
 * request whose {@code Host} is not its own address (DNS rebinding), and an API request whose {@code Origin} is not
 * its own (cross-site requests). An operation of the page ({@link Operations}) runs one command of the CLI: one that
 * reads is a job ({@link Jobs}) with {@code --read-only}; a change goes in two steps, a plan that the person confirms in
 * the page, then the send of that plan only. A change in several steps is a job that asks while it runs. One change
 * runs at a time; reads go on. The page sends and gets files by an identifier, never by a path. Thread-safe.
 */
public final class UiServer implements AutoCloseable {

    /** The most octets of the body of a request. */
    public static final int MAX_BODY = 64 * 1024;
    /** The most plans that wait for the confirmation of the person. */
    public static final int MAX_PLANS = 16;
    /** The longest time that the stop waits for the request that runs, in seconds. */
    static final int STOP_WAIT_SECONDS = 10;
    /** The most characters of the error output of a change. */
    private static final int MAX_ERROR = 64 * 1024;
    /** How long a plan stays valid. */
    public static final Duration PLAN_TTL = Duration.ofMinutes(5);
    /** The name of the session cookie. */
    public static final String COOKIE = "bacnet-ui";

    private static final String RESULT = "/api/result/";
    private static final String FILE = "/api/files/";
    private static final String ASK = "/api/ask/";
    private static final String PASSWORD = "/api/password/";
    private static final String OCTETS = "application/octet-stream";
    private static final String GONE = "the question does not wait any more";
    private static final String NOT_THE_NAME = "what you typed is not the name that the page asks for. Nothing was sent.";
    /** The most octets of a password: 20 characters of 4 octets. */
    private static final int MAX_PASSWORD = 80;
    /** The most requests of a plan that the page gets; the comparison at the send uses all of them. */
    private static final int MAX_SHOWN = 2000;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** The threads that answer requests; the event streams hold {@value #MAX_STREAMS} of them at most. */
    static final int THREADS = 16;
    /** The most event streams, one for each open page. */
    static final int MAX_STREAMS = 4;
    /** The most events in one write to a stream. */
    private static final int STREAM_BATCH = 500;
    /** How often a silent stream gets a comment, which finds a page that went away. */
    private static final long KEEP_ALIVE_MILLIS = 10_000;
    /** How long a change waits for the end of another one, in seconds. */
    private static final int CHANGE_WAIT_SECONDS = 30;
    /** Where the page gets the nonce of its load. */
    private static final String NONCE = "@NONCE@";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'%s; img-src 'self'; "
            + "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    private static final JsonReader.Limits LARGE = new JsonReader.Limits(64 << 20, 64, 20_000_000, 1 << 20);
    private static final String JS = "text/javascript; charset=utf-8";
    private static final String CSS = "text/css; charset=utf-8";
    private static final String HTML = "text/html; charset=utf-8";
    /** The files of the page, by their path; the resource has the same name. */
    private static final Map<String, String> FILES = Map.ofEntries(
            Map.entry("index.html", HTML),
            Map.entry("app.css", CSS),
            Map.entry("icon.svg", "image/svg+xml"),
            Map.entry("third-party/vue.runtime.global.prod.js", JS),
            Map.entry("third-party/vuetify.min.js", JS),
            Map.entry("third-party/vuetify.min.css", CSS),
            Map.entry("app.js", JS),
            Map.entry("api.js", JS),
            Map.entry("brand.js", JS),
            Map.entry("chart.js", JS),
            Map.entry("device-alarms.js", JS),
            Map.entry("device-checks.js", JS),
            Map.entry("device-logs.js", JS),
            Map.entry("device-maintenance.js", JS),
            Map.entry("dialogs.js", JS),
            Map.entry("fields.js", JS),
            Map.entry("format.js", JS),
            Map.entry("help-panel.js", JS),
            Map.entry("help.js", JS),
            Map.entry("icons.js", JS),
            Map.entry("nav.js", JS),
            Map.entry("palette.js", JS),
            Map.entry("parts.js", JS),
            Map.entry("results.js", JS),
            Map.entry("store.js", JS),
            Map.entry("task.js", JS),
            Map.entry("view-about.js", JS),
            Map.entry("view-activity.js", JS),
            Map.entry("view-alarms.js", JS),
            Map.entry("view-changes.js", JS),
            Map.entry("view-checks.js", JS),
            Map.entry("view-commission.js", JS),
            Map.entry("view-compare.js", JS),
            Map.entry("view-device.js", JS),
            Map.entry("view-network.js", JS),
            Map.entry("view-object.js", JS),
            Map.entry("view-points.js", JS),
            Map.entry("view-schedule.js", JS),
            Map.entry("view-settings.js", JS),
            Map.entry("view-simulate.js", JS),
            Map.entry("view-site.js", JS),
            Map.entry("view-watch.js", JS));

    /** Runs one command of the CLI. */
    @FunctionalInterface
    public interface Runner {

        /**
         * Runs a command.
         *
         * @param run the command and what goes with it
         * @param out the standard output
         * @param err the error output
         * @return the exit code
         */
        int run(Run run, Writer out, Writer err);
    }

    /**
     * One command to run.
     *
     * @param args every word, the global options first
     * @param workspace the directory where it reads and writes its files; empty for the directory of {@code ui}
     * @param stops where the command registers what to do when it must stop
     * @param confirmer the answers of the person; a command that reads never asks
     * @param progress gets the progress of a long command
     */
    public record Run(List<String> args, Optional<Path> workspace, Host.Shutdown stops, Confirmer confirmer,
            Host.Progress progress) {
        /** Copies the list. */
        public Run {
            args = List.copyOf(args);
        }
    }

    /**
     * The settings that the person can change in the page.
     *
     * @param timeout the timeout of a request, such as {@code 3s}, or {@code null} for the one of the site
     * @param retries the retries of a request, or {@code null} for the ones of the site
     * @param refresh whether each command reads the network instead of the cache
     * @param anomalyReports whether the notes of a job have the reports of anomalies
     * @param verbose whether the notes of a job have each request
     */
    public record Settings(String timeout, Integer retries, boolean refresh, boolean anomalyReports, boolean verbose) {

        /** The options of the command line. */
        List<String> words() {
            List<String> w = new ArrayList<>();
            if (timeout != null) {
                w.add("--timeout=" + timeout);
            }
            if (retries != null) {
                w.add("--retries=" + retries);
            }
            if (refresh) {
                w.add("--refresh");
            }
            if (anomalyReports) {
                w.add("--anomaly-reports");
            }
            if (verbose) {
                w.add("--verbose");
            }
            return w;
        }

        /** Whether the client must start again to use the other settings. */
        boolean sameClient(Settings o) {
            return Objects.equals(timeout, o.timeout) && Objects.equals(retries, o.retries)
                    && anomalyReports == o.anomalyReports;
        }

        private Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("timeout", timeout);
            m.put("retries", retries);
            m.put("refresh", refresh);
            m.put("anomalyReports", anomalyReports);
            m.put("verbose", verbose);
            return m;
        }
    }

    private record Outcome(int code, String out, String err) {
    }

    /**
     * What the page shows of the run, and what it uses.
     *
     * @param site the site profile, or {@code null}
     * @param readOnly why the changes are refused, or {@code null} when they are allowed
     * @param version the version of the CLI
     * @param options the global options that the page cannot change
     * @param settings the settings at the start
     * @param client the local address and port of the client, or {@code null} when no network is chosen
     * @param files the state directory of the files of the page
     * @param configurations the {@code serve} configurations that the page can run
     * @param restart closes the client so that the next command opens one; {@code false} when a command uses it
     */
    public record Info(String site, String readOnly, String version, List<String> options, Settings settings,
            InetSocketAddress client, Path files, List<Path> configurations, BooleanSupplier restart) {
        /** Copies the lists. */
        public Info {
            options = List.copyOf(options);
            configurations = List.copyOf(configurations);
        }
    }

    private record Plan(Operations.Call call, String shown, List<Map<String, Object>> requests, String question,
            String expected, Instant expires) {
    }

    private final HttpServer http;
    private final ExecutorService executor;
    private final Runner runner;
    private final Info info;
    private final Clock clock;
    private final Consumer<String> trace;
    private final Jobs jobs;
    private final PageFiles files;
    private final Semaphore streams = new Semaphore(MAX_STREAMS);
    private final ReentrantLock changes = new ReentrantLock(true);
    private final String token;
    private final String self;
    private final Set<String> hosts;
    private final Set<String> origins;
    private final Map<String, byte[]> content = new LinkedHashMap<>();
    private final Map<String, Plan> plans = new ConcurrentHashMap<>();
    private volatile Settings settings;
    private volatile Map<String, Object> operations;

    private UiServer(HttpServer http, ExecutorService executor, Runner runner, Info info, Clock clock,
            Consumer<String> trace) throws IOException {
        this.http = http;
        this.executor = executor;
        this.runner = runner;
        this.info = info;
        this.clock = clock;
        this.trace = trace;
        this.settings = info.settings();
        this.files = new PageFiles(info.files(), HexFormat.of().formatHex(nonce(8)), info.configurations());
        this.files.open();
        this.jobs = new Jobs(clock, this::written, files::forget, Jobs.ASK_MILLIS);
        byte[] t = new byte[32];
        RANDOM.nextBytes(t);
        this.token = HexFormat.of().formatHex(t);
        int port = http.getAddress().getPort();
        this.self = http.getAddress().getAddress() instanceof Inet6Address
                ? "[" + http.getAddress().getAddress().getHostAddress() + "]"
                : http.getAddress().getAddress().getHostAddress();
        this.hosts = Set.of(self + ":" + port, "localhost:" + port);
        this.origins = Set.of("http://" + self + ":" + port, "http://localhost:" + port);
        for (String f : FILES.keySet()) {
            try (InputStream in = UiServer.class.getResourceAsStream(f)) {
                if (in == null) {
                    throw new IOException("the file " + f + " of the page is missing from the jar");
                }
                content.put(f, in.readAllBytes());
            }
        }
    }

    /**
     * Starts the server.
     *
     * @param listen a loopback address and a TCP port, 0 for a free port
     * @param runner runs the commands
     * @param info what the page shows of the run
     * @param clock the clock of the plans
     * @param trace the trace lines
     * @return the server, which runs
     * @throws IOException if the port cannot be opened
     * @throws IllegalArgumentException if the address is not a loopback address
     */
    public static UiServer start(InetSocketAddress listen, Runner runner, Info info, Clock clock,
            Consumer<String> trace) throws IOException {
        if (!listen.getAddress().isLoopbackAddress()) {
            throw new IllegalArgumentException("the explorer listens on a loopback address only");
        }
        HttpServer http = HttpServer.create(listen, 16);
        ExecutorService executor = Executors.newFixedThreadPool(THREADS, Threads.daemon("bacnet-ui"));
        UiServer server;
        try {
            server = new UiServer(http, executor, runner, info, clock, trace);
        } catch (IOException e) {
            executor.shutdownNow();
            throw e;
        }
        http.createContext("/", server::handle);
        http.setExecutor(executor);
        http.start();
        return server;
    }

    /** The files that a job wrote, as the page sees them. */
    private List<Map<String, Object>> written(String job) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PageFiles.Result f : files.results(job)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", f.name());
            m.put("size", f.size());
            out.add(m);
        }
        return out;
    }

    /** The address to open in the browser, with the token of the session. */
    public URI url() {
        return URI.create("http://" + self + ":" + http.getAddress().getPort() + "/?token=" + token);
    }

    /** The address and port where the server listens. */
    public InetSocketAddress address() {
        return http.getAddress();
    }

    /**
     * Stops the server: it stops to accept requests, stops the jobs, and lets the change that runs end, for
     * {@value #STOP_WAIT_SECONDS} s at most, so that a confirmed change is sent and written to the audit trail in
     * full. Then it interrupts the request.
     */
    @Override
    public void close() {
        http.stop(0);
        executor.shutdown();
        jobs.close();
        try {
            if (!executor.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                trace.accept("ui: a request did not end in " + STOP_WAIT_SECONDS + " s: interrupted");
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        files.close();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            Headers h = ex.getResponseHeaders();
            h.set("Content-Security-Policy", CSP.formatted(""));
            h.set("X-Content-Type-Options", "nosniff");
            h.set("X-Frame-Options", "DENY");
            h.set("Referrer-Policy", "no-referrer");
            h.set("Cache-Control", "no-store");
            h.set("Cross-Origin-Opener-Policy", "same-origin");
            h.set("Cross-Origin-Resource-Policy", "same-origin");
            String host = ex.getRequestHeaders().getFirst("Host");
            if (host == null || !hosts.contains(host)) {
                text(ex, 421, "This server answers only at its own address.");
                return;
            }
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getRawPath();
            String query = ex.getRequestURI().getRawQuery();
            if (method.equals("GET") && path.equals("/") && query != null && query.startsWith("token=")) {
                if (!same(query.substring("token=".length()), token)) {
                    unknown(ex, "The key in this address is not valid.");
                    return;
                }
                h.set("Set-Cookie", COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Strict");
                h.set("Location", "/");
                ex.sendResponseHeaders(303, -1);
                return;
            }
            if (!authenticated(ex)) {
                unknown(ex, "This page needs the key of the session.");
                return;
            }
            if (method.equals("GET")) {
                get(ex, path, query);
                return;
            }
            boolean put = method.equals("PUT") && path.startsWith(FILE);
            if (!put && !method.equals("POST")) {
                h.set("Allow", "GET, POST");
                text(ex, 405, "Method not allowed.");
                return;
            }
            String origin = ex.getRequestHeaders().getFirst("Origin");
            String site = ex.getRequestHeaders().getFirst("Sec-Fetch-Site");
            if (origin == null || !origins.contains(origin) || (site != null && !site.equals("same-origin"))) {
                text(ex, 403, "Cross-site requests are refused.");
                return;
            }
            boolean octets = put || path.startsWith(PASSWORD);
            String type = ex.getRequestHeaders().getFirst("Content-Type");
            if (type == null || !type.startsWith(octets ? OCTETS : "application/json")) {
                text(ex, 415, octets ? "Send octets." : "Send JSON.");
                return;
            }
            if (put) {
                upload(ex);
                return;
            }
            if (octets) {
                password(ex, path.substring(PASSWORD.length()));
                return;
            }
            byte[] body = ex.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) {
                text(ex, 413, "The request is over " + MAX_BODY + " octets.");
                return;
            }
            Map<String, Object> request;
            try {
                request = JsonReader.readObject(new String(body, StandardCharsets.UTF_8));
            } catch (JsonException e) {
                json(ex, 400, Map.of("error", "the request is not JSON: " + e.getMessage()));
                return;
            }
            switch (path) {
                case "/api/jobs" -> start(ex, request);
                case "/api/stop" -> json(ex, 200, Map.of("stopping", request.get("job") instanceof String id
                        && jobs.cancel(id)));
                case "/api/answer" -> answer(ex, request);
                case "/api/settings" -> settings(ex, request);
                case "/api/plan" -> plan(ex, request);
                case "/api/send" -> sendPlan(ex, request);
                case "/api/cancel" -> {
                    if (request.get("plan") instanceof String id) {
                        plans.remove(id);
                    }
                    json(ex, 200, Map.of("cancelled", true));
                }
                default -> text(ex, 404, "Not found.");
            }
        } catch (RuntimeException e) {
            trace.accept("ui: " + Text.oneLine(String.valueOf(e)));
            internalError(ex);
        }
    }

    private void get(HttpExchange ex, String path, String query) throws IOException {
        String site = ex.getRequestHeaders().getFirst("Sec-Fetch-Site");
        if (path.startsWith("/api/") && site != null && !site.equals("same-origin")) {
            text(ex, 403, "Cross-site requests are refused.");
        } else if (path.equals("/") && query == null) {
            page(ex, 200, new String(content.get("index.html"), StandardCharsets.UTF_8));
        } else if (query == null && !path.equals("/index.html") && FILES.containsKey(path.substring(1))) {
            send(ex, 200, FILES.get(path.substring(1)), content.get(path.substring(1)));
        } else if (path.equals("/api/info")) {
            json(ex, 200, information());
        } else if (path.equals("/api/operations")) {
            json(ex, 200, operations());
        } else if (path.equals("/api/jobs")) {
            json(ex, 200, jobs.list());
        } else if (path.equals("/api/events")) {
            events(ex, query);
        } else if (path.startsWith(ASK)) {
            Optional<Map<String, Object>> q = jobs.question(path.substring(ASK.length()));
            json(ex, q.isPresent() ? 200 : 404, q.orElse(Map.of("error", "the question does not wait any more")));
        } else if (path.startsWith(RESULT)) {
            result(ex, path.substring(RESULT.length()), "download".equals(query));
        } else if (path.startsWith(FILE)) {
            String[] at = path.substring(FILE.length()).split("/", -1);
            Optional<PageFiles.Result> f = at.length == 2 ? files.result(at[0], at[1]) : Optional.empty();
            if (f.isEmpty()) {
                text(ex, 404, "The file is not kept any more: run the command again.");
            } else {
                String name = f.get().name();
                attachment(ex, name.substring(name.lastIndexOf('/') + 1), f.get().size(), f.get().path());
            }
        } else {
            text(ex, 404, "Not found.");
        }
    }

    private Map<String, Object> information() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("site", info.site());
        m.put("readOnly", info.readOnly());
        m.put("version", info.version());
        m.put("client", info.client() == null ? null : info.client().getAddress().getHostAddress() + ":"
                + info.client().getPort());
        m.put("options", info.options());
        m.put("settings", settings.toJson());
        m.put("planMinutes", PLAN_TTL.toMinutes());
        m.put("configurations", files.configurations());
        m.put("keptDirectory", files.keptRoot().toString());
        m.put("kept", files.keptList());
        return m;
    }

    /** The table of the operations, with the descriptions that the program gives of itself. Made once. */
    private Map<String, Object> operations() {
        Map<String, Object> m = operations;
        if (m == null) {
            Jobs.Captured out = new Jobs.Captured(Jobs.MAX_RESULT);
            runner.run(new Run(List.of("describe", "--output=json"), Optional.empty(),
                    (name, action) -> () -> { }, q -> Optional.empty(), (what, done, total) -> { }), out,
                    new Jobs.Captured(MAX_ERROR));
            try {
                m = OperationTexts.of(JsonReader.readObject(out.toString(), LARGE));
            } catch (JsonException e) {
                throw new IllegalStateException("the program does not describe itself", e);
            }
            operations = m;
        }
        return m;
    }

    /** The standard output of a job: for the page, or as a download. */
    private void result(HttpExchange ex, String id, boolean download) throws IOException {
        Optional<Jobs.Output> result = jobs.output(id);
        if (result.isEmpty()) {
            json(ex, 404, Map.of("error", "the result is not kept any more: run it again"));
            return;
        }
        String format = result.get().format();
        byte[] body = result.get().text().getBytes(StandardCharsets.UTF_8);
        if (download) {
            attachment(ex, result.get().operation() + "-" + id + "." + (format.isEmpty() ? "txt" : format));
            send(ex, 200, OCTETS, body);
        } else if (format.equals("json")) {
            send(ex, 200, "application/json; charset=utf-8", result.get().text().isBlank()
                    ? "null".getBytes(StandardCharsets.UTF_8) : body);
        } else {
            send(ex, 200, "text/plain; charset=utf-8", body);
        }
    }

    /** The headers of a download: the browser saves it, and never shows it as a page of this server. */
    private static void attachment(HttpExchange ex, String name) {
        ex.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; sandbox");
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\""
                + name.replaceAll("[^A-Za-z0-9._ ()+-]", "_") + "\"");
    }

    private static void attachment(HttpExchange ex, String name, long size, Path file) throws IOException {
        attachment(ex, name);
        ex.getResponseHeaders().set("Content-Type", OCTETS);
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            ex.sendResponseHeaders(200, size == 0 ? -1 : size);
            if (size > 0) {
                try (OutputStream out = ex.getResponseBody()) {
                    in.transferTo(out);
                }
            }
        }
    }

    private void upload(HttpExchange ex) throws IOException {
        try {
            String name = ex.getRequestURI().getPath().substring(FILE.length());
            json(ex, 200, Map.of("file", files.upload(name, ex.getRequestBody()), "name", name));
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    /** The password of a device: octets, not JSON, so that every copy of it can be cleared. */
    private void password(HttpExchange ex, String target) throws IOException {
        String[] at = target.split("/", -1);
        byte[] body = ex.getRequestBody().readNBytes(MAX_PASSWORD + 1);
        CharBuffer chars = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(body));
        Arrays.fill(body, (byte) 0);
        char[] secret = new char[chars.remaining()];
        chars.get(secret);
        Arrays.fill(chars.array(), '\0');
        if (at.length != 2 || body.length > MAX_PASSWORD) {
            Arrays.fill(secret, '\0');
            json(ex, 400, Map.of("error", "the password is too long"));
            return;
        }
        if (jobs.answer(at[0], at[1], "password", null, new Jobs.Answer(true, secret)) != Jobs.Answered.TAKEN) {
            Arrays.fill(secret, '\0');
            json(ex, 410, Map.of("error", GONE));
            return;
        }
        json(ex, 200, Map.of("taken", true));
    }

    private void answer(HttpExchange ex, Map<String, Object> request) throws IOException {
        boolean yes = Boolean.TRUE.equals(request.get("yes"));
        switch (jobs.answer(request.get("job"), request.get("ask"), "confirm", request.get("typed"),
                new Jobs.Answer(yes, null))) {
            case TAKEN -> json(ex, 200, Map.of("taken", true));
            case NOT_THE_NAME -> json(ex, 400, Map.of("error", NOT_THE_NAME));
            default -> json(ex, 410, Map.of("error", GONE));
        }
    }

    private void settings(HttpExchange ex, Map<String, Object> request) throws IOException {
        Settings s;
        try {
            Object timeout = request.get("timeout");
            Object retries = request.get("retries");
            if (timeout != null && !(timeout instanceof String t && Durations.parse(t).filter(d -> Durations.within(d,
                    Limits.MIN_TIMEOUT, Limits.MAX_TIMEOUT)).isPresent())) {
                throw new IllegalArgumentException("the timeout is 100ms to 60s");
            }
            if (retries != null && !(retries instanceof Long n && n >= 0 && n <= Limits.MAX_RETRIES)) {
                throw new IllegalArgumentException("the retries are 0 to " + Limits.MAX_RETRIES);
            }
            s = new Settings((String) timeout, retries == null ? null : ((Long) retries).intValue(),
                    Boolean.TRUE.equals(request.get("refresh")), Boolean.TRUE.equals(request.get("anomalyReports")),
                    Boolean.TRUE.equals(request.get("verbose")));
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", String.valueOf(e.getMessage())));
            return;
        }
        if (!s.sameClient(settings) && !info.restart().getAsBoolean()) {
            json(ex, 409, Map.of("error", "a task uses the network now: wait for its end, or stop it, then change the "
                    + "settings"));
            return;
        }
        settings = s;
        json(ex, 200, s.toJson());
    }

    /** Sends a page, with a new nonce in it and in the policy: the styles that its script adds need the nonce. */
    private static void page(HttpExchange ex, int status, String html) throws IOException {
        String nonce = Base64.getEncoder().encodeToString(nonce(18));
        ex.getResponseHeaders().set("Content-Security-Policy", CSP.formatted(" 'nonce-" + nonce + "'"));
        send(ex, status, HTML, html.replace(NONCE, nonce).getBytes(StandardCharsets.UTF_8));
    }

    /** The answer to a request without the key of the session: it loads nothing. */
    private static void unknown(HttpExchange ex, String why) throws IOException {
        page(ex, 401, """
                <!DOCTYPE html>
                <html lang="en"><head><meta charset="utf-8"><title>No session · bacnet · Monindo</title>
                <style nonce="@NONCE@">:root{color-scheme:light dark}
                body{font:16px/1.5 system-ui,sans-serif;max-width:34rem;margin:15vh auto;padding:0 1.5rem}
                strong{font-size:1.5rem;font-weight:600}</style></head>
                <body><p><strong>Monindo</strong> bacnet</p><h1>No session</h1>
                <p>@WHY@</p><p>Open the address that <code>bacnet ui</code> wrote in the terminal. If the command does
                not run any more, start it again.</p></body></html>
                """.replace("@WHY@", why));
    }

    /**
     * The events of all jobs, as server-sent events. A page gives the last number that it has: in the query at its
     * start, and in {@code Last-Event-ID} when the browser connects again.
     */
    private void events(HttpExchange ex, String query) throws IOException {
        String last = ex.getRequestHeaders().getFirst("Last-Event-ID");
        if (last == null && query != null && query.startsWith("after=")) {
            last = query.substring("after=".length());
        }
        if (last == null || !last.matches("[0-9]{1,15}")) {
            text(ex, 400, "Give the number of the last event.");
            return;
        }
        if (!streams.tryAcquire()) {
            text(ex, 429, MAX_STREAMS + " pages are open already.");
            return;
        }
        try {
            ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            ex.sendResponseHeaders(200, 0);
            long after = Long.parseLong(last);
            OutputStream out = ex.getResponseBody();
            out.write(": open\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            while (!jobs.closed()) {
                StringBuilder sb = new StringBuilder();
                for (Jobs.Event e : jobs.after(after, STREAM_BATCH, KEEP_ALIVE_MILLIS)) {
                    after = e.id();
                    sb.append("id: ").append(after).append("\ndata: ").append(Json.write(e.data(), false))
                            .append("\n\n");
                }
                out.write((sb.isEmpty() ? ": \n\n" : sb.toString()).getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            streams.release();
        }
    }

    /** Answers 500, when the answer has not started. */
    private void internalError(HttpExchange ex) {
        try {
            text(ex, 500, "Internal error.");
        } catch (IOException | RuntimeException e) {
            trace.accept("ui: the answer had started: " + Text.oneLine(String.valueOf(e)));
        }
    }

    private boolean authenticated(HttpExchange ex) {
        List<String> cookies = ex.getRequestHeaders().get("Cookie");
        if (cookies == null) {
            return false;
        }
        for (String header : cookies) {
            for (String c : header.split(";")) {
                String t = c.strip();
                if (t.startsWith(COOKIE + "=") && same(t.substring(COOKIE.length() + 1), token)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean same(String given, String expected) {
        return MessageDigest.isEqual(given.getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII));
    }

    private Optional<Operations.Call> parse(HttpExchange ex, Map<String, Object> request, boolean plan)
            throws IOException {
        Optional<Operations.Operation> o = Operations.find(request.get("operation"))
                .filter(x -> (x.mode() == Operations.Mode.CHANGE) == plan);
        if (o.isEmpty()) {
            json(ex, 400, Map.of("error", "unknown operation"));
            return Optional.empty();
        }
        try {
            Operations.Call call = Operations.call(o.get(), request.get("arguments"), request.get("format"));
            address(call);
            return Optional.of(call);
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", "invalid arguments: " + e.getMessage()));
            return Optional.empty();
        }
    }

    /** Refuses a service on the address and port of the client of the page. */
    private void address(Operations.Call call) {
        if (call.operation().mode() != Operations.Mode.SERVICE || info.client() == null) {
            return;
        }
        String bind = null;
        String port = Integer.toString(NetworkSettings.DEFAULT_PORT);
        for (Operations.Given g : call.given()) {
            if ("--bind".equals(g.arg().option())) {
                bind = g.values().get(0);
            } else if ("--port".equals(g.arg().option())) {
                port = g.values().get(0);
            }
        }
        if (bind != null && port.equals(Integer.toString(info.client().getPort()))) {
            InetAddress own = info.client().getAddress();
            InetAddress its = Addresses.literal(bind, "--bind");
            if (own.isAnyLocalAddress() || its.isAnyLocalAddress() || own.equals(its)) {
                throw new IllegalArgumentException("the page itself uses port " + port + " of this address: give "
                        + "another port or another address");
            }
        }
    }

    /** Every word of a command: the options of this run, the settings of the page, then the call. */
    private List<String> words(Operations.Call call, Operations.Paths paths) {
        List<String> all = new ArrayList<>(globals(call));
        all.addAll(call.words(paths));
        return all;
    }

    private List<String> globals(Operations.Call call) {
        Set<String> own = call.globals();
        List<String> all = new ArrayList<>(info.options());
        all.addAll(settings.words());
        boolean profile = call.operation().name().equals("site-add");
        all.removeIf(w -> own.contains(w.contains("=") ? w.substring(0, w.indexOf('=')) : w)
                || (profile && w.equals("--read-only"))); // there, the option is a field of the profile
        return all;
    }

    private String shown(Operations.Call call) {
        String options = Operations.shell(globals(call));
        return "bacnet " + (options.isEmpty() ? "" : options + " ") + call.shown(files.names());
    }

    private void start(HttpExchange ex, Map<String, Object> request) throws IOException {
        Optional<Operations.Call> parsed = parse(ex, request, false);
        if (parsed.isEmpty()) {
            return;
        }
        Operations.Call call = parsed.get();
        String id = jobs.nextId();
        Path workspace = files.workspace(id);
        Optional<Map<String, Object>> job;
        try {
            List<String> words = words(call, files.in(workspace));
            Optional<Path> dir = call.operation().here() ? Optional.empty() : Optional.of(workspace);
            job = jobs.start(id, call, shown(call), request.get("arguments"), (out, err, io) -> run(call, words, dir,
                    out, err, io));
        } catch (IllegalArgumentException e) {
            files.forget(id);
            json(ex, 400, Map.of("error", "invalid arguments: " + e.getMessage()));
            return;
        }
        if (job.isEmpty()) {
            files.forget(id);
            json(ex, 429, Map.of("error", Jobs.MAX_RUNNING + " tasks run already: wait for one, or stop it"));
        } else {
            json(ex, 200, job.get());
        }
    }

    private int run(Operations.Call call, List<String> words, Optional<Path> dir, Writer out, Writer err, Jobs.Io io) {
        boolean asks = call.operation().mode() == Operations.Mode.DIALOG;
        Asking confirmer = new Asking(call, io, err);
        try {
            return runner.run(new Run(words, dir, io.stops()::register,
                    asks ? confirmer : question -> Optional.empty(), io::progress), out, err);
        } finally {
            if (changes.isHeldByCurrentThread()) {
                changes.unlock();
            }
        }
    }

    /**
     * Asks the person while a job runs. After a yes, the job holds the lock of the changes until its end: no other
     * change goes between its steps.
     */
    private final class Asking implements Confirmer {
        private final Operations.Call call;
        private final Jobs.Io io;
        private final Writer err;

        Asking(Operations.Call call, Jobs.Io io, Writer err) {
            this.call = call;
            this.io = io;
            this.err = err;
        }

        @Override
        public Optional<Boolean> ask(String question) {
            return confirm(List.of(), question);
        }

        @Override
        public Optional<Boolean> confirm(List<? extends Request> plan, String question) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "confirm");
            m.putAll(shownPlan(plan.stream().map(SafetyGate::data).toList(), question));
            try {
                boolean yes = io.ask(m, expected(call, plan)).map(Jobs.Answer::yes).orElse(false);
                if (yes && !changes.isHeldByCurrentThread() && !changes.tryLock(CHANGE_WAIT_SECONDS,
                        TimeUnit.SECONDS)) {
                    err.write("another change runs: wait for its end, then start again\n");
                    return Optional.of(false);
                }
                return Optional.of(yes);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.of(false);
            } catch (IOException e) {
                return Optional.of(false);
            }
        }

        @Override
        public Optional<char[]> password(String prompt) {
            try {
                return io.ask(Map.of("kind", "password", "question", prompt), null).map(Jobs.Answer::secret);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
    }

    /** What the person must type before a change that is hard to take back, or {@code null}. */
    private static String expected(Operations.Call call, List<? extends Request> plan) {
        for (Request r : plan) {
            if (r instanceof Announcement a && a.target().equals(Announcement.EVERY_DEVICE)) {
                return Announcement.EVERY_DEVICE;
            }
        }
        if (!call.operation().typed() || plan.isEmpty()) {
            return null;
        }
        return switch (plan.get(0)) {
            case Announcement a -> a.target();
            case Action a -> Integer.toString(a.device().instance());
            case Change c -> Integer.toString(c.device().instance());
        };
    }

    /** The plan for the page: every request, up to a limit that the page names. */
    private static Map<String, Object> shownPlan(List<Map<String, Object>> requests, String question) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("question", question);
        m.put("total", requests.size());
        m.put("requests", requests.size() > MAX_SHOWN ? requests.subList(0, MAX_SHOWN) : requests);
        return m;
    }

    /** Runs a change. Only one runs at a time, so that two pages never change one device together. */
    private Optional<Outcome> change(HttpExchange ex, Operations.Call call, Confirmer confirmer) throws IOException {
        try {
            if (!changes.tryLock(CHANGE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                json(ex, 409, Map.of("error", "another change runs: wait for its end. Nothing was sent."));
                return Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            json(ex, 503, Map.of("error", "bacnet ui stops. Nothing was sent."));
            return Optional.empty();
        }
        String id = "change-" + HexFormat.of().formatHex(nonce(8));
        try {
            Path workspace = files.workspace(id);
            Jobs.Captured out = new Jobs.Captured(Jobs.MAX_RESULT);
            Jobs.Captured err = new Jobs.Captured(MAX_ERROR);
            int code = runner.run(new Run(words(call, files.in(workspace)), Optional.of(workspace),
                    (name, action) -> () -> { }, confirmer, (what, done, total) -> { }), out, err);
            return Optional.of(new Outcome(code, out.toString(), err.toString()));
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", "invalid arguments: " + e.getMessage()));
            return Optional.empty();
        } finally {
            files.forget(id);
            changes.unlock();
        }
    }

    /** Keeps the plan that a command shows, and answers whether it is the one that the person confirmed. */
    private static final class Planner implements Confirmer {
        private final Plan confirmed;
        private List<Map<String, Object>> requests = List.of();
        private List<? extends Request> plan = List.of();
        private String question;
        private boolean changed;

        Planner(Plan confirmed) {
            this.confirmed = confirmed;
        }

        @Override
        public Optional<Boolean> ask(String q) {
            return confirm(List.of(), q);
        }

        @Override
        public Optional<Boolean> confirm(List<? extends Request> p, String q) {
            plan = List.copyOf(p);
            requests = p.stream().map(SafetyGate::data).toList();
            question = q;
            boolean same = confirmed != null && q.equals(confirmed.question()) && requests.equals(confirmed.requests());
            changed = !same;
            return Optional.of(same);
        }
    }

    private void plan(HttpExchange ex, Map<String, Object> request) throws IOException {
        Optional<Operations.Call> call = parse(ex, request, true);
        if (call.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        plans.values().removeIf(p -> p.expires().isBefore(now));
        if (plans.size() >= MAX_PLANS) {
            json(ex, 429, Map.of("error", MAX_PLANS + " changes wait for a confirmation already"));
            return;
        }
        String shown;
        try {
            shown = shown(call.get());
        } catch (IllegalArgumentException e) {
            json(ex, 400, Map.of("error", "invalid arguments: " + e.getMessage()));
            return;
        }
        Planner planner = new Planner(null);
        Optional<Outcome> o = change(ex, call.get(), planner);
        if (o.isEmpty()) {
            return;
        }
        if (planner.question == null) {
            json(ex, 200, outcome(o.get()));
            return;
        }
        String id = HexFormat.of().formatHex(nonce(16));
        String expected = expected(call.get(), planner.plan);
        plans.put(id, new Plan(call.get(), shown, planner.requests, planner.question, expected, now.plus(PLAN_TTL)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plan", id);
        m.putAll(shownPlan(planner.requests, planner.question));
        m.put("type", expected);
        m.put("command", shown);
        json(ex, 200, m);
    }

    private void sendPlan(HttpExchange ex, Map<String, Object> request) throws IOException {
        Plan p = request.get("plan") instanceof String id ? plans.get(id) : null;
        if (p != null && p.expected() != null && !(request.get("typed") instanceof String t
                && p.expected().equals(t.strip()))) {
            json(ex, 400, Map.of("error", NOT_THE_NAME));
            return;
        }
        if (p == null || !plans.remove(request.get("plan"), p) || p.expires().isBefore(clock.instant())) {
            json(ex, 410, Map.of("error", "the plan is unknown, used or expired (after " + PLAN_TTL.toMinutes()
                    + " min): plan the change again. Nothing was sent."));
            return;
        }
        Planner planner = new Planner(p);
        Optional<Outcome> sent = change(ex, p.call(), planner);
        if (sent.isEmpty()) {
            return;
        }
        Outcome o = sent.get();
        if (planner.changed) {
            json(ex, 200, Map.of("code", o.code(), "error", "not sent: the change is not the one that you confirmed "
                    + "(the value before, or the device, changed). Plan it again. Nothing was sent."));
            return;
        }
        trace.accept("ui: " + p.call().operation().name() + ": exit " + o.code());
        json(ex, 200, outcome(o));
    }

    private static byte[] nonce(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static Map<String, Object> outcome(Outcome o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", o.code());
        Object result = null;
        if (!o.out().isBlank()) {
            try {
                result = JsonReader.read(o.out(), LARGE);
            } catch (JsonException e) {
                result = null;
            }
        }
        m.put("result", result);
        String err = o.err().strip();
        m.put("error", err.isEmpty() ? null : err.length() > 8192 ? err.substring(0, 8192) + "…" : err);
        return m;
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", Json.write(body, false).getBytes(StandardCharsets.UTF_8));
    }

    private static void text(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
