package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.kb.Kb;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The CLI on the module path, as a separate Java process: the module descriptor lets picocli read every class that it
 * needs. The other tests run on the class path, which does not check it.
 */
class ModulePathTest {

    private static final List<String> MODULE_JARS = List.of("picocli-", "snakeyaml-engine-", "bacnet-common-",
            "bacnet-client-", "bacnet-server-");

    private static String modulePath() {
        List<String> path = new ArrayList<>(List.of(Kb.basedir().resolve("target/classes").toString()));
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            String name = Path.of(entry).getFileName().toString();
            if (name.endsWith(".jar") && !name.endsWith("-tests.jar")
                    && MODULE_JARS.stream().anyMatch(name::startsWith)) {
                path.add(entry);
            }
        }
        assertThat(path).hasSize(1 + MODULE_JARS.size());
        return String.join(File.pathSeparator, path);
    }

    private static CliRun java(String... args) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-p", modulePath(), "-m", "com.monindo.protocol.bacnet.cli/com.monindo.protocol.bacnet.cli.Main"));
        line.addAll(List.of(args));
        Process p = new ProcessBuilder(line).start();
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        byte[] err = p.getErrorStream().readAllBytes();
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return new CliRun(p.exitValue(), new String(out, StandardCharsets.UTF_8),
                new String(err, StandardCharsets.UTF_8));
    }

    @Test
    void theCommandsRunOnTheModulePath() throws IOException, InterruptedException {
        CliRun describe = java("--output", "json", "describe");
        assertThat(describe.err()).isEmpty();
        assertThat(describe.code()).isZero();
        assertThat(describe.out()).isEqualTo(CliRun.of("describe").out());
        CliRun version = java("version", "-o", "table");
        assertThat(version.code()).isZero();
        assertThat(version.out()).startsWith("bacnet         " + BuildInfo.load().cli());
        assertThat(java("--output", "xml", "version").code()).isEqualTo(ExitCode.USAGE.code());
    }
}
