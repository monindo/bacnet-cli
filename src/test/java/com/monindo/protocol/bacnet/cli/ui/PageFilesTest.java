package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The files of the page: references in the place of paths, limits, and what is removed at the end. */
class PageFilesTest {

    @TempDir
    Path dir;

    private PageFiles open(String name) throws IOException {
        PageFiles f = new PageFiles(dir.resolve("ui"), name, List.of(dir.resolve("a.yaml")));
        f.open();
        return f;
    }

    private static InputStream text(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    /** A stream of zeros of this size. */
    private static InputStream zeros(long size) {
        return new InputStream() {
            private long left = size;

            @Override
            public int read() {
                return left-- > 0 ? 0 : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (left <= 0) {
                    return -1;
                }
                int n = (int) Math.min(len, left);
                left -= n;
                return n;
            }
        };
    }

    @Test
    void aNameIsNeverAPath() throws Exception {
        try (PageFiles f = open("1")) {
            for (String bad : List.of("", "../x", "a/b", "a\\b", ".hidden", "-x", "a\u0000b", "a\u202eb", "x".repeat(129))) {
                assertThatThrownBy(() -> f.upload(bad, text("x"))).as(bad).isInstanceOf(IllegalArgumentException.class);
            }
            for (String bad : List.of("u:9", "u:../lock", "j:1/../lock", "j:1/x", "k:sc/../x", "/etc/hosts", "")) {
                assertThatThrownBy(() -> f.file(bad)).as(bad).isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("choose it again");
            }
            assertThat(f.configuration("0")).endsWith("a.yaml");
            assertThatThrownBy(() -> f.configuration("1")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void anUploadThatIsTooLargeIsNotKept() throws Exception {
        try (PageFiles f = open("1")) {
            assertThatThrownBy(() -> f.upload("big.bin", zeros(PageFiles.MAX_UPLOAD + 1)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64 MiB");
            try (var s = Files.list(dir.resolve("ui/session-1/uploads"))) {
                assertThat(s).isEmpty();
            }
            assertThat(Files.readString(Path.of(f.file(f.upload("a b.txt", text("ok")))))).isEqualTo("ok");
        }
    }

    @Test
    void aSetIsACopyInTheDirectoryOfTheJob() throws Exception {
        try (PageFiles f = open("1")) {
            String main = f.upload("P_EDE.csv", text("1"));
            String units = f.upload("P_Units.csv", text("2"));
            Path work = f.workspace("7");
            assertThat(f.in(work).ede(List.of(main, units))).startsWith(work.toString()).endsWith("P_EDE.csv");
            assertThatThrownBy(() -> f.in(work.resolve("b")).ede(List.of(units))).hasMessageContaining("exactly one");
            assertThatThrownBy(() -> f.in(work.resolve("c")).set(List.of(main, main))).hasMessageContaining("same name");
            assertThat(f.names().ede(List.of(units, main))).isEqualTo("P_EDE.csv");
            assertThat(f.results("7")).noneMatch(r -> r.name().startsWith("input"));
            Files.writeString(work.resolve("out.json"), "{}");
            Files.createSymbolicLink(work.resolve("link.json"), dir.resolve("a.yaml"));
            assertThat(f.results("7")).extracting(PageFiles.Result::name).contains("out.json").doesNotContain("link.json");
            assertThat(f.file("j:7/out.json")).isEqualTo(work.resolve("out.json").toString());
            f.forget("7");
            assertThat(work).doesNotExist();
            assertThat(f.results("7")).isEmpty();
        }
    }

    @Test
    void theEndRemovesTheSessionAndKeepsWhatStays() throws Exception {
        Path stale = Files.createDirectories(dir.resolve("ui/session-0"));
        Files.writeString(stale.resolve("lock"), "");
        try (PageFiles f = open("1"); PageFiles g = open("2")) {
            assertThat(stale).doesNotExist();
            assertThat(dir.resolve("ui/session-1")).as("another run uses it").exists();
            Files.writeString(Path.of(f.keptDirectory("sc", "lab")).resolve("ca.pem"), "x");
            assertThat(g.keptList()).hasSize(1).first().satisfies(m -> assertThat(m).containsEntry("name", "lab")
                    .containsEntry("files", List.of("ca.pem")));
            assertThat(g.file("k:sc/lab/ca.pem")).endsWith("ca.pem");
        }
        assertThat(dir.resolve("ui/session-1")).doesNotExist();
        assertThat(dir.resolve("ui/session-2")).doesNotExist();
        assertThat(dir.resolve("ui/kept/sc/lab/ca.pem")).exists();
    }
}
