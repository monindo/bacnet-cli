package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.BuildInfo;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.net.Inet6Address;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The report of the checks of a device: its model, the normalised outcomes, the JSON document, the table and the text
 * at the end of the run. The report holds the address, the names and the values of the device.
 */
final class ProbeReport {

    /** Where the user can send a report. */
    static final String MAIL = "dev@monindo.com";
    /** The most findings that a check keeps. */
    static final int MAX_FINDINGS = 32;
    /** The most checks in a report. */
    static final int MAX_CHECKS = 64;
    /** The most points in a report. */
    static final int MAX_POINTS = 500;
    /** The longest name or value in a report, in characters. */
    static final int MAX_VALUE = 200;

    /** The answer is one that the standard allows. */
    static final String PASS = "pass";
    /** The device needs a known variant, and the client works with it. */
    static final String VARIANT = "variant";
    /** A difference to investigate. */
    static final String FAIL = "fail";
    /** The device does not have the function. */
    static final String NOT_APPLICABLE = "not-applicable";
    /** No answer after the retries. */
    static final String NO_ANSWER = "no-answer";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern REPORT_ID = Pattern.compile("\\(report ([0-9a-f]{8})\\)$");
    private static final Pattern SECURITY = Pattern.compile("\"security\"\\s*:\\s*true");

    private ProbeReport() {
    }

    /**
     * One item that a check found.
     *
     * @param where the object and property, such as {@code analog-input,3 present-value}
     * @param problem what is different
     * @param actual the normalised outcome of the request
     */
    record Finding(String where, String problem, Map<String, Object> actual) {
    }

    /**
     * The outcome of one check.
     *
     * @param name the name of the check
     * @param outcome {@code pass}, {@code variant}, {@code fail}, {@code not-applicable} or {@code no-answer}
     * @param expected what the standard asks for, in a few words
     * @param reason why the check is not applicable, or a note; empty if none
     * @param requests the number of requests sent
     * @param findings what is different, at most {@value #MAX_FINDINGS}; only for {@code fail} and {@code variant}
     * @param more the number of findings that were not kept
     * @param facts what the check measured
     */
    record Check(String name, String outcome, String expected, String reason, int requests, List<Finding> findings,
            int more, Map<String, Object> facts) {
    }

    /** The object and the property of a finding. */
    static String where(ObjectIdentifier o, PropertyIdentifier prop) {
        return Values.object(o) + " " + prop.name();
    }

    /** Device text for the report: on one line, printable in ASCII tools, and cut. */
    static String text(String s, int max) {
        String line = Text.oneLine(s);
        StringBuilder sb = new StringBuilder(Math.min(line.length(), max));
        for (int i = 0; i < line.length() && sb.length() < max; i++) {
            char c = line.charAt(i);
            if (Character.isSurrogate(c) || Character.getType(c) == Character.FORMAT) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.length() > max ? sb.substring(0, max) : sb.toString();
    }

    /** The normalised outcome of a value: its type and its text. */
    static Map<String, Object> ok(BACnetValue v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "ok");
        m.put("type", type(v));
        m.put("value", text(Values.plain(v), MAX_VALUE));
        return m;
    }

    private static Object type(BACnetValue v) {
        try {
            return JsonReader.readObject(((Json.Raw) Values.json(v)).json()).get("type");
        } catch (JsonException e) {
            return "unknown";
        }
    }

    /** The normalised outcome of one property of a grouped read. */
    static Map<String, Object> result(PropertyResult r) {
        if (r == null) {
            return Map.of("kind", "harness-error", "detail", "no result for the property");
        }
        return r.value().map(ProbeReport::ok).orElseGet(() -> error(r.error().orElseThrow()));
    }

    /** The normalised outcome of an error of the device. */
    static Map<String, Object> error(BACnetError e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "error");
        m.put("error", Map.of("class", e.errorClass().name(), "code", e.errorCode().name()));
        return m;
    }

    /** The normalised outcome of a failed request. */
    static Map<String, Object> outcome(BACnetException e) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (e) {
            case BACnetErrorException err -> {
                return error(err.error());
            }
            case BACnetRejectException r -> {
                m.put("kind", "reject");
                m.put("reason", r.reason().name());
            }
            case BACnetAbortException a -> {
                m.put("kind", "abort");
                m.put("reason", a.reason().name());
                m.put("fromServer", a.fromServer());
            }
            case BACnetTimeoutException t -> m.put("kind", "timeout");
            case BACnetDeviceNotFoundException d -> m.put("kind", "device-not-found");
            case BACnetProtocolException x -> {
                m.put("kind", "protocol-error");
                Matcher id = REPORT_ID.matcher(String.valueOf(x.getMessage()));
                if (id.find()) {
                    m.put("report", id.group(1));
                }
            }
            case BACnetOverloadException o -> m.put("kind", "overload");
            case BACnetTransportException t -> m.put("kind", "transport-error");
            default -> m.put("kind", "harness-error");
        }
        return m;
    }

    /**
     * The report as JSON data.
     *
     * @param context the run
     * @param schema the schema of the report
     * @param limits the settings of the command, after the timeout and the retries
     * @param p the device and what was read
     * @param checks the checks
     * @param anomalies the anomaly reports of the libraries
     * @return the document; its {@code id} is random
     */
    static Map<String, Object> document(Context context, String schema, Map<String, Object> limits, DeviceProbe p,
            List<Check> checks, List<Json.Raw> anomalies) {
        BuildInfo build = BuildInfo.load();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schema", schema);
        r.put("id", String.format("%08x", RANDOM.nextInt()));
        r.put("time", Instant.now(context.host().clock()).truncatedTo(ChronoUnit.SECONDS).toString());
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("bacnet-cli", build.cli());
        tool.put("bacnet-common", build.common());
        tool.put("bacnet-client", build.client());
        r.put("tool", tool);
        r.put("java", text(Runtime.version().toString(), 40));
        r.put("os", text(System.getProperty("os.name", "unknown"), 40));
        r.put("dataLink", dataLink(p.session.network()));
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("timeoutMs", p.session.network().timeout().toMillis());
        settings.put("retries", p.session.network().retries());
        settings.putAll(limits);
        r.put("settings", settings);
        r.put("peer", p.peer);
        r.put("checks", checks.stream().map(ProbeReport::json).toList());
        r.put("points", p.points);
        if (p.morePoints > 0) {
            r.put("morePoints", p.morePoints);
        }
        r.put("anomalies", anomalies);
        return r;
    }

    private static Map<String, Object> json(Check c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("check", c.name());
        m.put("outcome", c.outcome());
        m.put("expected", c.expected());
        if (!c.reason().isEmpty()) {
            m.put("reason", c.reason());
        }
        m.put("requests", c.requests());
        if (!c.facts().isEmpty()) {
            m.put("facts", c.facts());
        }
        List<Object> findings = new ArrayList<>();
        for (Finding f : c.findings()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("where", f.where());
            x.put("problem", f.problem());
            x.put("actual", f.actual());
            findings.add(x);
        }
        m.put("findings", findings);
        if (c.more() > 0) {
            m.put("moreFindings", c.more());
        }
        return m;
    }

    private static String dataLink(NetworkSettings s) {
        if (s.secureConnect().isPresent()) {
            return "sc";
        }
        return s.bind().filter(a -> a instanceof Inet6Address).isPresent() ? "bip6" : "bip";
    }

    /** The default file of a report, in the working directory: {@code probe-20261226-3fa94c11.json}. */
    static String fileName(String command, Map<String, Object> report) {
        return command + "-" + report.get("time").toString().substring(0, 10).replace("-", "") + "-"
                + report.get("id") + ".json";
    }

    /** Whether a library marked one of its anomaly reports as a possible security problem. */
    static boolean security(List<Json.Raw> anomalies) {
        return anomalies.stream().anyMatch(a -> SECURITY.matcher(a.json()).find());
    }

    /** The end of a run: what the file holds, and what the user can do with it. */
    static void end(Context context, Path file, List<Json.Raw> anomalies) {
        context.note("report written: " + file);
        context.note("It holds the address, the object names and the values of the device.");
        if (security(anomalies)) {
            context.note("It can show a security problem of the library. Do not publish it. Please send it to " + MAIL
                    + " only, as SECURITY.md of the project says.");
        } else {
            context.note("Please help us: send it to " + MAIL + ", also when every check passes.");
        }
        context.note("The command did not send the report.");
    }

    /** Prints the checks as a table, with the number of each outcome. */
    static void table(Context context, List<Check> checks, int anomalies) {
        Table t = new Table("CHECK", "OUTCOME", "REQUESTS", "DETAIL");
        for (Check c : checks) {
            String detail = c.reason();
            if (!c.findings().isEmpty()) {
                Finding f = c.findings().get(0);
                detail = f.where() + ": " + f.problem() + " (" + describe(f.actual()) + ")"
                        + (c.findings().size() + c.more() > 1 ? ", and " + (c.findings().size() + c.more() - 1)
                        + " more" : "");
            }
            t.row(c.name(), c.outcome(), c.requests(), detail);
        }
        context.print(t.render());
        Map<String, Long> counts = new TreeMap<>();
        checks.forEach(c -> counts.merge(c.outcome(), 1L, Long::sum));
        StringBuilder sb = new StringBuilder();
        counts.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ", ").append(v).append(' ').append(k));
        context.println(sb + (anomalies > 0 ? "; " + anomalies + " anomaly reports" : ""));
    }

    private static String describe(Map<String, Object> actual) {
        Object kind = actual.get("kind");
        if (actual.get("error") instanceof Map<?, ?> e) {
            return "error " + e.get("class") + ":" + e.get("code");
        }
        if (actual.containsKey("reason")) {
            return kind + " " + actual.get("reason");
        }
        if (actual.containsKey("type")) {
            return "a value of type " + actual.get("type") + ": " + actual.get("value");
        }
        return String.valueOf(kind);
    }
}
