package com.monindo.protocol.bacnet.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.monindo.protocol.bacnet.kb.Kb;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The golden files of the JSON outputs, under {@code src/test/resources/golden}. Each schema has one. Write them again
 * with {@code -Dbacnet.regen=true}, then review the difference.
 */
public final class Golden {

    private Golden() {
    }

    /**
     * Checks an output against its golden file.
     *
     * @param name the file name, such as {@code read.json}
     * @param actual the output
     */
    public static void check(String name, String actual) {
        Path file = Kb.basedir().resolve("src/test/resources/golden").resolve(name);
        String text = actual.replace("\r\n", "\n");
        try {
            if (Boolean.getBoolean("bacnet.regen")) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, text, StandardCharsets.UTF_8);
                return;
            }
            assertEquals(Files.readString(file, StandardCharsets.UTF_8), text, "the output differs from " + file
                    + "; write it again with -Dbacnet.regen=true if the change is intended");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
