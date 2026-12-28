package com.monindo.protocol.bacnet.cli.sim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.server.StateBatch;
import com.monindo.protocol.bacnet.server.StoredState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SimPartsTest {

    @TempDir
    Path dir;

    private static List<Double> run(Generator kind, long seed, double start, int steps) {
        List<Double> values = new ArrayList<>();
        AnalogSteps g = new AnalogSteps(kind, seed);
        g.add(0, 100, start, values::add);
        for (int i = 0; i < steps; i++) {
            g.step();
        }
        return values;
    }

    @Test
    void theGeneratorsStayInTheRange() {
        assertThat(run(Generator.RAMP, 1, 98, 3)).containsExactly(99.0, 100.0, 0.0);
        assertThat(run(Generator.WALK, 7, 50, 200)).allMatch(v -> v >= 0 && v <= 100)
                .isEqualTo(run(Generator.WALK, 7, 50, 200)).isNotEqualTo(run(Generator.WALK, 8, 50, 200));
        List<Double> sine = run(Generator.SINE, 1, 50, 200);
        assertThat(sine).allMatch(v -> v >= 0 && v <= 100);
        assertThat(sine.get(0)).isEqualTo(sine.get(100));
        assertThat(sine.get(24)).isCloseTo(100.0, org.assertj.core.data.Offset.offset(0.001));
        List<Double> square = run(Generator.SQUARE, 1, 0, 100);
        assertThat(square.stream().filter(v -> v == 100.0).count()).isEqualTo(50);
        assertThat(run(Generator.RAMP, 1, Double.NaN, 1)).containsExactly(1.0);
        assertThat(Generator.SINE).hasToString("sine");
    }

    @Test
    void aTargetThatRefusesAValueIsDropped() {
        AnalogSteps g = new AnalogSteps(Generator.RAMP, 1);
        g.add(5, 5, 5, v -> {
            throw new IllegalStateException("gone");
        });
        assertThat(g.size()).isOne();
        g.step();
        assertThat(g.size()).isZero();
        assertThatThrownBy(() -> g.add(2, 1, 1, v -> { })).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> g.add(Double.NaN, 1, 1, v -> { })).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theStateStoreKeepsTheStatesAcrossALoad() throws IOException {
        ObjectIdentifier ao = new ObjectIdentifier(ObjectType.ANALOG_OUTPUT, 1);
        ObjectIdentifier bo = new ObjectIdentifier(ObjectType.BINARY_OUTPUT, 2);
        FileStateStore store = new FileStateStore(dir, 6001);
        assertThat(store.load()).isEmpty();
        store.commit(new StateBatch(List.of(new StoredState(ao, new byte[] {1, 2}), new StoredState(bo,
                new byte[] {3})), Set.of()));
        store.commit(new StateBatch(List.of(), Set.of(bo)));
        assertThat(Files.readString(store.file())).startsWith("{\"schema\":\"bacnet-cli/sim-state/1\",\"device\":6001");
        List<StoredState> loaded = new FileStateStore(dir, 6001).load();
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).object()).isEqualTo(ao);
        assertThat(loaded.get(0).state()).containsExactly(1, 2);
        assertThat(new FileStateStore(dir, 6002).load()).isEmpty();
        Files.copy(store.file(), dir.resolve("6002.state.json"));
        assertThatThrownBy(() -> new FileStateStore(dir, 6002).load()).hasMessageContaining("device 6002");
        for (String bad : List.of("{", "[]", "{\"schema\":\"bacnet-cli/sim-state/1\",\"device\":6001,\"states\":[1]}",
                "{\"schema\":\"bacnet-cli/sim-state/1\",\"device\":6001,\"states\":[{\"object\":\"nope:1\","
                        + "\"state\":\"AQ==\"}]}",
                "{\"schema\":\"bacnet-cli/sim-state/1\",\"device\":6001,\"states\":[{\"object\":\"ao:1\","
                        + "\"state\":\"AQ==\"},{\"object\":\"ao:1\",\"state\":\"AQ==\"}]}")) {
            Files.writeString(store.file(), bad);
            assertThatThrownBy(store::load).as(bad).isInstanceOf(IOException.class);
        }
        Files.writeString(store.file(), "x".repeat(Limits.SIM_STATE_BYTES + 1));
        assertThatThrownBy(store::load).isInstanceOf(IOException.class);
        store.erase();
        assertThat(store.file()).doesNotExist();
        assertThat(store.load()).isEmpty();
        assertThatThrownBy(() -> store.commit(new StateBatch(List.of(new StoredState(ao,
                new byte[Limits.SIM_STATE_BYTES])),
                Set.of()))).hasMessageContaining("bytes");
    }
}
