package com.monindo.protocol.bacnet.cli.safety;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** No secret comes from the command line: no option of any command takes a password, a key or a token. */
class SecretsTest {

    private static final List<String> SECRET_WORDS = List.of("password", "passwd", "secret", "token", "key",
            "credential", "pin");

    @Test
    void noOptionTakesASecret() throws Exception {
        CliRun r = CliRun.of("describe");
        assertThat(r.code()).isZero();
        List<String> names = new ArrayList<>();
        collect(JsonReader.readObject(r.out()), names);
        assertThat(names).as("the options of every command").hasSizeGreaterThan(50);
        for (String name : names) {
            String n = name.toLowerCase(Locale.ROOT);
            assertThat(SECRET_WORDS).as(name).noneMatch(w -> n.matches("--(.*-)?" + w + "(-.*)?"));
        }
    }

    private static void collect(Map<?, ?> command, List<String> names) {
        for (Object o : (List<?>) command.get("options")) {
            for (Object n : (List<?>) ((Map<?, ?>) o).get("names")) {
                names.add((String) n);
            }
        }
        for (Object c : (List<?>) command.get("commands")) {
            collect((Map<?, ?>) c, names);
        }
    }
}
