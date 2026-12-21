package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.http.HttpFetch;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Bounds;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs one source once and gives its reading, with the limits of the configuration. Each failure maps to a
 * Reliability: communication-failure for a timeout or an HTTP error, unreliable-other for the other causes. A
 * {@code static} source gives its value; a {@code stdin} or {@code generator} source is not run here. Thread-safe.
 */
final class Sampler {

    /** The environment variables of the computer that a program keeps. */
    static final java.util.List<String> KEPT = java.util.List.of("PATH", "HOME", "LANG");

    private final Bounds bounds;
    private final Map<String, String> base;
    private final HttpFetch http;

    /**
     * Makes a sampler.
     *
     * @param bounds the limits
     * @param environment the environment of the CLI: only {@code PATH}, {@code HOME} and {@code LANG} are kept
     * @param http the HTTP client
     */
    Sampler(Bounds bounds, Map<String, String> environment, HttpFetch http) {
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        Map<String, String> kept = new LinkedHashMap<>();
        for (String k : KEPT) {
            String v = environment.get(k);
            if (v != null) {
                kept.put(k, v);
            }
        }
        this.base = Map.copyOf(kept);
        this.http = Objects.requireNonNull(http, "http");
    }

    /**
     * The environment of a program of {@code serve}: {@code PATH}, {@code HOME}, {@code LANG} of the CLI, and the
     * {@code BACNET_*} variables given.
     *
     * @param bacnet the {@code BACNET_*} variables
     * @return the environment
     */
    Map<String, String> environment(Map<String, String> bacnet) {
        Map<String, String> env = new LinkedHashMap<>(base);
        env.putAll(bacnet);
        return env;
    }

    /** The limits. */
    Bounds bounds() {
        return bounds;
    }

    /**
     * Runs the source of a point once.
     *
     * @param device the device of the point
     * @param p the point; its source is {@code static}, {@code exec}, {@code file} or {@code http}
     * @return the reading, or empty for a source that is not run once ({@code stdin}, {@code generator})
     * @throws InterruptedException if the thread is interrupted
     */
    Optional<Reading> sample(Device device, Point p) throws InterruptedException {
        Shape shape = Shape.of(p);
        ServeConfig.Source source = p.source().orElseThrow();
        return switch (source) {
            case ServeConfig.Static s -> Optional.of(Reading.of(s.value()));
            case ServeConfig.Exec e -> Optional.of(exec(device, p, shape, e));
            case ServeConfig.FileRead f -> Optional.of(file(shape, f));
            case ServeConfig.Http h -> Optional.of(http(shape, h));
            case ServeConfig.Stdin s -> Optional.empty();
            case ServeConfig.Gen g -> Optional.empty();
        };
    }

    private Reading exec(Device device, Point p, Shape shape, ServeConfig.Exec e) throws InterruptedException {
        Map<String, String> env = environment(Map.of("BACNET_DEVICE", Integer.toString(device.instance()),
                "BACNET_OBJECT", p.id().toString()));
        Scripts.Result r = Scripts.run(e.argv(), env, new byte[0], e.timeout(), bounds.outputBytes());
        if (!r.ok()) {
            return Reading.failure(r.timedOut() ? Reading.COMMUNICATION_FAILURE : Reading.UNRELIABLE_OTHER,
                    r.why(e.timeout(), bounds.outputBytes()));
        }
        return PointValues.read(shape, e.parse(), r.text(), e.scale(), e.offset());
    }

    private Reading file(Shape shape, ServeConfig.FileRead f) {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(f.path())) {
            bytes = in.readNBytes(bounds.outputBytes() + 1);
        } catch (NoSuchFileException e) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the file does not exist");
        } catch (IOException | SecurityException e) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the file cannot be read");
        }
        if (bytes.length > bounds.outputBytes()) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the file is longer than " + bounds.outputBytes()
                    + " bytes");
        }
        return PointValues.read(shape, f.parse(), new String(bytes, StandardCharsets.UTF_8), f.scale(), f.offset());
    }

    private Reading http(Shape shape, ServeConfig.Http h) throws InterruptedException {
        HttpFetch.Answer a = http.get(h.uri(), h.timeout(), bounds.httpBytes());
        if (a.timedOut()) {
            return Reading.failure(Reading.COMMUNICATION_FAILURE, "no answer in " + Durations.format(h.timeout()));
        }
        if (a.status() < 0) {
            return Reading.failure(Reading.COMMUNICATION_FAILURE, "no answer: " + a.failure());
        }
        if (a.status() < 200 || a.status() >= 300) {
            return Reading.failure(Reading.COMMUNICATION_FAILURE, "HTTP status " + a.status());
        }
        if (a.overLimit()) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the answer is longer than " + bounds.httpBytes()
                    + " bytes");
        }
        if (h.pointer().isEmpty()) {
            return PointValues.read(shape, h.parse(), a.text(), h.scale(), h.offset());
        }
        Object document;
        try {
            document = JsonReader.read(a.text(), new JsonReader.Limits(Math.max(1, bounds.httpBytes()), 32, 100_000,
                    256 * 1024));
        } catch (JsonException e) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the answer is not JSON");
        }
        Optional<Object> at = JsonPointer.get(document, h.pointer().get());
        if (at.isEmpty()) {
            return Reading.failure(Reading.UNRELIABLE_OTHER, "the answer has no value at the JSON pointer");
        }
        return PointValues.json(shape, at.get(), h.scale(), h.offset());
    }

    /** The text of a value for a line or a variable: a number, {@code active} or {@code inactive}, or a state. */
    static String text(BACnetValue v) {
        return switch (v) {
            case BACnetValue.Real r -> Float.toString(r.value());
            case BACnetValue.Enumerated e -> e.value() == 1 ? "active" : e.value() == 0 ? "inactive"
                    : Long.toString(e.value());
            case BACnetValue.Unsigned u -> Long.toString(u.value());
            case BACnetValue.Null n -> "null";
            default -> v.toString();
        };
    }
}
