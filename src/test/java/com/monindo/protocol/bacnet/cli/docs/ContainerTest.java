package com.monindo.protocol.bacnet.cli.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig;
import com.monindo.protocol.bacnet.cli.serve.ServeConfigReader;
import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The static part of the container image: its recipe, and the configuration files of its test and of the guide. */
class ContainerTest {

    private static final String LABEL = "org.opencontainers.image.";
    private static final String GUIDE = "docs/how-to/run-serve-as-a-service.md";

    @TempDir
    Path dir;

    private static String text(String file) throws IOException {
        return Files.readString(Kb.basedir().resolve(file), StandardCharsets.UTF_8);
    }

    /** The instructions of the Dockerfile, each on one line, without comments. */
    private static List<String> instructions() throws IOException {
        return text("container/Dockerfile").replaceAll("(?m)^#.*\n", "").replaceAll("\\\\\n\\s*", "").lines()
                .filter(l -> !l.isBlank()).toList();
    }

    private static List<String> all(String instruction) throws IOException {
        return instructions().stream().filter(l -> l.startsWith(instruction + " "))
                .map(l -> l.substring(instruction.length() + 1)).toList();
    }

    @Test
    void theBaseImageIsPinnedAndTheBuildDownloadsNothingElse() throws IOException {
        assertThat(all("FROM")).singleElement().asString()
                .matches("eclipse-temurin:21-jre-noble@sha256:[0-9a-f]{64}");
        assertThat(all("COPY")).containsExactly("--chmod=0644 bacnet.jar /opt/bacnet/bacnet.jar");
        assertThat(all("ADD")).isEmpty();
        // A "# syntax=" line downloads a builder.
        assertThat(text("container/Dockerfile")).doesNotContain("apt-get", "curl", "wget", "syntax=");
    }

    @Test
    void theImageKeepsItsInterface() throws IOException {
        assertThat(all("USER")).containsExactly("10001:10001");
        assertThat(all("ENTRYPOINT")).containsExactly("[\"bacnet\"]");
        assertThat(all("CMD")).containsExactly("[\"serve\", \"/etc/bacnet/serve.yaml\"]");
        assertThat(all("EXPOSE")).containsExactly("47808/udp");
        assertThat(all("ENV")).containsExactly("BACNET_CONFIG_DIR=/etc/bacnet BACNET_STATE_DIR=/var/lib/bacnet");
        assertThat(all("ARG")).containsExactly("VERSION=dev", "REVISION=unknown", "CREATED=1970-01-01T00:00:00Z");
        assertThat(all("HEALTHCHECK")).isEmpty();
        assertThat(all("RUN")).singleElement().asString().contains("exec java -jar /opt/bacnet/bacnet.jar \"$@\"");
    }

    @Test
    void theLabelsAreComplete() throws IOException {
        assertThat(all("LABEL")).singleElement().asString().isEqualTo(String.join(" ",
                LABEL + "title=\"bacnet-cli\"",
                LABEL + "description=\"Find, read, write and simulate BACnet devices\"",
                LABEL + "vendor=\"Monindo\"",
                LABEL + "licenses=\"AGPL-3.0-only\"",
                LABEL + "source=\"https://github.com/monindo/bacnet-cli\"",
                LABEL + "version=\"$VERSION\"",
                LABEL + "revision=\"$REVISION\"",
                LABEL + "created=\"$CREATED\"",
                LABEL + "base.name=\"docker.io/library/eclipse-temurin:21-jre-noble\""));
    }

    /** A configuration, without its state directory: that one exists in the image only. */
    private ServeConfig config(String text) {
        assertThat(text).contains("\nstate-dir: /var/lib/bacnet\n");
        return ServeConfigReader.parse(text.replaceAll("(?m)^state-dir: .*$", ""), dir.resolve("serve.yaml"));
    }

    @Test
    void theFilesOfTheSmokeTestAcceptNoWriter() throws IOException {
        for (String file : List.of("serve.yaml", "reload.yaml")) {
            ServeConfig c = config(text("container/smoke/" + file));
            assertThat(c.allowFrom()).as(file).isEmpty();
            assertThat(c.devices().get(0).objects()).as(file).anyMatch(ServeConfig.Point::writable);
        }
    }

    @Test
    void theExampleOfTheGuideIsAValidFileThatAcceptsNoWriter() throws IOException {
        String guide = text(GUIDE);
        int start = guide.indexOf("```yaml\n", guide.indexOf("### Run it without the host network"))
                + "```yaml\n".length();
        ServeConfig c = config(guide.substring(start, guide.indexOf("```", start)));
        assertThat(c.network().flatMap(SiteProfile.Network::bind)).contains("0.0.0.0");
        assertThat(c.allowFrom()).isEmpty();
    }

    @Test
    void theGuideAndTheSmokeTestUseTheHardeningOptions() throws IOException {
        for (String file : List.of(GUIDE, "container/smoke.sh")) {
            assertThat(text(file)).as(file)
                    .contains("--read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges");
        }
    }
}
