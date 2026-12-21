package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.http.HttpFetch;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * The check of a configuration: each {@code exec}, {@code file} and {@code http} source runs once, at most
 * {@code limits.scripts} at a time; a {@code static} source gives its value; a {@code stdin} or {@code generator}
 * source is not run. No BACnet socket opens, and no {@code on-write} program runs.
 */
public final class ServeCheck {

    private ServeCheck() {
    }

    /**
     * The check of one source.
     *
     * @param device the device instance
     * @param point the object
     * @param kind the kind of source
     * @param reading what the run gave, or empty for a source that is not run
     */
    public record Row(int device, Point point, String kind, Optional<Reading> reading) {

        /** Checks the parts. */
        public Row {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(reading, "reading");
        }

        /** The value, or empty. */
        public Optional<BACnetValue> value() {
            return reading.flatMap(Reading::value);
        }

        /** The name of the Reliability, or empty for a source that is not run. */
        public Optional<String> reliability() {
            return reading.map(r -> PointValues.name(r.reliability()));
        }

        /** The cause of a fault, or an empty text. */
        public String why() {
            return reading.map(Reading::why).orElse("");
        }

        /** Whether the run gave a fault. */
        public boolean fault() {
            return reading.filter(r -> r.reliability() != Reading.NO_FAULT).isPresent();
        }
    }

    /**
     * Runs the check.
     *
     * @param config the configuration
     * @param environment the environment of the CLI
     * @return one row for each object with a source, in the order of the file
     * @throws InterruptedException if the thread is interrupted
     */
    public static List<Row> run(ServeConfig config, Map<String, String> environment) throws InterruptedException {
        Sampler sampler = new Sampler(config.bounds(), environment, new HttpFetch(Limits.SERVE_HTTP_TIMEOUT));
        Semaphore slots = new Semaphore(config.bounds().scripts());
        List<Future<Row>> futures = new ArrayList<>();
        try (ExecutorService runs = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("bacnet-serve-check-", 0).factory())) {
            for (Device d : config.devices()) {
                for (Point p : d.objects()) {
                    if (p.source().isEmpty()) {
                        continue;
                    }
                    futures.add(runs.submit(() -> {
                        slots.acquire();
                        try {
                            return new Row(d.instance(), p, p.source().get().kind(), sampler.sample(d, p));
                        } finally {
                            slots.release();
                        }
                    }));
                }
            }
            List<Row> rows = new ArrayList<>();
            for (Future<Row> f : futures) {
                try {
                    rows.add(f.get());
                } catch (ExecutionException e) {
                    throw new IllegalStateException("a check failed", e.getCause());
                }
            }
            return rows;
        }
    }
}
