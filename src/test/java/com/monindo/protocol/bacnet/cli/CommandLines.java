package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code bacnet …} command lines of a Markdown text, checked against the JSON of {@code bacnet describe}: each
 * command and each option must exist. For the skills and the documentation pages.
 */
public final class CommandLines {

    private static final Pattern CODE = Pattern.compile("`(bacnet [^`]+)`");
    private static final Pattern WORD = Pattern.compile("\"([^\"]*)\"|(\\S+)");
    private static final String JAR = "java -jar bacnet.jar ";

    private final Map<String, Object> describe;

    private CommandLines(Map<String, Object> describe) {
        this.describe = describe;
    }

    /**
     * Reads the command tree of this version.
     *
     * @return the checker
     * @throws JsonException if the JSON of {@code describe} cannot be read
     */
    public static CommandLines ofThisVersion() throws JsonException {
        CliRun r = CliRun.of("describe");
        assertThat(r.code()).isZero();
        return new CommandLines(JsonReader.readObject(r.out()));
    }

    /**
     * The command lines of a Markdown text: the lines of code blocks that start with {@code bacnet } (or
     * {@code java -jar bacnet.jar }, read as {@code bacnet }), with their continuation lines joined and a {@code #}
     * comment removed, and the inline code that starts with {@code bacnet }.
     *
     * @param text the Markdown text
     * @return the lines, each starting with {@code bacnet }
     */
    public static List<String> of(String text) {
        List<String> lines = new ArrayList<>();
        boolean block = false;
        StringBuilder pending = null;
        for (String raw : text.split("\n", -1)) {
            String line = raw.strip();
            if (line.startsWith("```")) {
                block = !block;
                pending = null;
                continue;
            }
            if (block) {
                if (pending != null) {
                    pending.append(' ').append(line);
                } else if (line.startsWith("bacnet ") || line.startsWith(JAR)) {
                    pending = new StringBuilder(line.startsWith(JAR) ? "bacnet " + line.substring(JAR.length())
                            : line);
                }
                if (pending != null) {
                    if (pending.toString().endsWith("\\")) {
                        pending.setLength(pending.length() - 1);
                    } else {
                        String l = pending.toString();
                        int comment = l.indexOf(" #");
                        lines.add((comment < 0 ? l : l.substring(0, comment)).strip());
                        pending = null;
                    }
                }
                continue;
            }
            Matcher m = CODE.matcher(raw);
            while (m.find()) {
                lines.add(m.group(1));
            }
        }
        return lines;
    }

    /**
     * Walks the words of a line through the command tree: each word before the first parameter must be a command,
     * and each option must be an option of the command or a global option.
     *
     * @param where the file, for the message
     * @param line a line that starts with {@code bacnet }
     */
    public void check(String where, String line) {
        List<String> words = words(line);
        Map<?, ?> command = describe;
        Map<String, Map<?, ?>> global = options(describe, true);
        boolean positional = false;
        for (int i = 1; i < words.size(); i++) {
            String w = words.get(i);
            if (w.equals("--")) {
                return; // the end of the options: only parameters follow
            }
            if (w.startsWith("--")) {
                String name = w.contains("=") ? w.substring(0, w.indexOf('=')) : w;
                Map<?, ?> o = options(command, false).getOrDefault(name, global.get(name));
                assertThat(o).as(where + ": " + line + ": " + name + " is not an option of "
                        + command.get("path")).isNotNull();
                if (!"flag".equals(o.get("type")) && !w.contains("=")) {
                    i++;
                }
                continue;
            }
            Map<?, ?> sub = positional ? null : ((List<?>) command.get("commands")).stream().map(c -> (Map<?, ?>) c)
                    .filter(c -> w.equals(c.get("name"))).findFirst().orElse(null);
            if (sub != null) {
                command = sub;
            } else {
                assertThat(((List<?>) command.get("parameters"))).as(where + ": " + line + ": " + w
                        + " is not a command of " + command.get("path")).isNotEmpty();
                positional = true;
            }
        }
    }

    private static Map<String, Map<?, ?>> options(Map<?, ?> command, boolean globalOnly) {
        Map<String, Map<?, ?>> out = new HashMap<>();
        for (Object o : (List<?>) command.get("options")) {
            Map<?, ?> opt = (Map<?, ?>) o;
            if (!globalOnly || Boolean.TRUE.equals(opt.get("global"))) {
                for (Object n : (List<?>) opt.get("names")) {
                    out.put((String) n, opt);
                }
            }
        }
        return out;
    }

    private static List<String> words(String line) {
        List<String> words = new ArrayList<>();
        Matcher m = WORD.matcher(line);
        while (m.find()) {
            words.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        return words;
    }
}
