package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Collects the anomaly reports that the libraries log while a command runs, to put them in its own report. The
 * libraries log each one as a line on the logger {@value #LOGGER}: a sentence, then the JSON report. Thread-safe;
 * {@link #close()} removes the collector.
 */
final class AnomalyCapture implements AutoCloseable {

    /** The logger of the anomaly reports of the libraries. */
    static final String LOGGER = "com.monindo.protocol.bacnet.anomaly";
    /** The most reports kept. */
    static final int MAX_REPORTS = 8;
    /** The longest line kept, in characters. */
    static final int MAX_LINE = 256 * 1024;
    private static final String START = "{\"schema\":\"bacnet-anomaly/1\"";

    private final Logger logger;
    private final boolean parents;
    private final Map<String, String> reports = new LinkedHashMap<>();
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord r) {
            take(r.getMessage());
        }

        @Override
        public void flush() {
            // nothing is buffered
        }

        @Override
        public void close() {
            // nothing to close
        }
    };

    /**
     * Starts the collection.
     *
     * @param echo whether the lines also go to the other handlers (standard error), as {@code --anomaly-reports}
     *        asks
     */
    AnomalyCapture(boolean echo) {
        logger = Logger.getLogger(LOGGER);
        parents = logger.getUseParentHandlers();
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
        if (!echo) {
            logger.setUseParentHandlers(false);
        }
    }

    private void take(String line) {
        if (line == null || line.length() > MAX_LINE) {
            return;
        }
        int i = line.indexOf(START);
        if (i < 0) {
            return;
        }
        String json = line.substring(i);
        Object id;
        try {
            id = JsonReader.readObject(json).get("id");
        } catch (JsonException | RuntimeException e) {
            return;
        }
        if (id instanceof String s) {
            synchronized (reports) {
                if (reports.size() < MAX_REPORTS) {
                    reports.putIfAbsent(s, json);
                    reports.notifyAll();
                }
            }
        }
    }

    /**
     * Waits until the reports of these identifiers are collected, at most a bounded time, then gives every report
     * collected so far. A report that the rate limit of the library held back never comes: the wait ends at the limit.
     *
     * @param ids the identifiers that the diagnostic events named
     * @param max the longest wait
     * @return the reports, as JSON, in the order of collection; at most {@value #MAX_REPORTS}
     * @throws InterruptedException if the thread is interrupted
     */
    List<Json.Raw> await(Set<String> ids, Duration max) throws InterruptedException {
        long end = System.nanoTime() + max.toNanos();
        synchronized (reports) {
            while (!reports.keySet().containsAll(ids) && reports.size() < MAX_REPORTS) {
                long left = end - System.nanoTime();
                if (left <= 0) {
                    break;
                }
                reports.wait(Math.max(1, left / 1_000_000));
            }
            List<Json.Raw> out = new ArrayList<>();
            reports.values().forEach(j -> out.add(new Json.Raw(j)));
            return out;
        }
    }

    @Override
    public void close() {
        logger.removeHandler(handler);
        logger.setUseParentHandlers(parents);
    }
}
