package com.monindo.protocol.bacnet.cli.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Commands that run at the same time keep what the others found in the cache. */
class SiteCacheTest {

    @TempDir
    Path dir;

    private static SiteCache.Device device(int instance, String name, Instant seen) {
        return new SiteCache.Device(instance, BACnetAddress.ip(new InetSocketAddress("192.0.2.30", 47808)),
                Optional.ofNullable(name), 999, 1476, "both", seen);
    }

    private SiteCache load() {
        return SiteCache.load(dir, "plant", Clock.systemUTC(), false);
    }

    @Test
    void twoWritersKeepTheNewerEntryOfEachDevice() throws Exception {
        Instant now = Instant.now();
        SiteCache one = load();
        SiteCache two = load();
        one.putDevices(List.of(device(1, "one", now), device(2, "new", now)));
        one.save();
        two.putDevices(List.of(device(2, "old", now.minusSeconds(60)), device(3, "three", now)));
        two.save();
        assertThat(load().devices()).extracting(SiteCache.Device::instance).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(load().devices()).filteredOn(d -> d.instance() == 2).extracting(d -> d.name().orElseThrow())
                .containsExactly("new");
    }

    @Test
    void manyWritersLoseNothing() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = new java.util.ArrayList<>();
            for (int i = 1; i <= 40; i++) {
                int n = i;
                all.add(pool.submit(() -> {
                    SiteCache c = load();
                    c.putDevices(List.of(device(n, null, Instant.now())));
                    return c.save();
                }));
            }
            for (Future<?> f : all) {
                f.get();
            }
        }
        assertThat(load().devices()).hasSize(40);
    }
}
