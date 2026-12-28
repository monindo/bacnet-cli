package com.monindo.protocol.bacnet.cli.ui;

import com.monindo.protocol.bacnet.cli.Ascii;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The table of the operations for the page: each argument with the text that {@code bacnet describe} gives for it. */
final class OperationTexts {

    private OperationTexts() {
    }

    /**
     * Joins the table and the description of the program.
     *
     * @param program the document of {@code bacnet describe}
     * @return the operations by name
     */
    static Map<String, Object> of(Map<String, Object> program) {
        Map<String, Object> all = new LinkedHashMap<>();
        for (Operations.Operation o : Operations.ALL) {
            Map<?, ?> command = command(program, o.command());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("command", String.join(" ", o.command()));
            m.put("description", command.get("description"));
            m.put("mode", Ascii.lower(o.mode().name()));
            m.put("format", o.format());
            m.put("formats", o.formats());
            m.put("lines", o.lines());
            List<Object> args = new ArrayList<>();
            int position = 0;
            for (Operations.Arg a : o.args()) {
                Map<?, ?> d = a.option() == null ? (Map<?, ?>) ((List<?>) command.get("parameters")).get(position++)
                        : option(command, a.option());
                args.add(argument(a, d));
            }
            m.put("args", args);
            all.put(o.name(), m);
        }
        return all;
    }

    private static Map<String, Object> argument(Operations.Arg a, Map<?, ?> d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", a.name());
        m.put("kind", Ascii.lower(a.kind().name()));
        m.put("required", a.required());
        m.put("option", a.option());
        if (a.kind() == Operations.Kind.INTEGER) {
            m.put("min", a.min());
            m.put("max", a.max());
        }
        if (!a.choices().isEmpty()) {
            m.put("choices", a.choices());
        }
        m.put("label", d.get("label"));
        m.put("description", d.get("description"));
        return m;
    }

    private static Map<?, ?> command(Map<?, ?> parent, List<String> words) {
        for (Object c : (List<?>) parent.get("commands")) {
            Map<?, ?> m = (Map<?, ?>) c;
            if (words.get(0).equals(m.get("name"))) {
                return words.size() == 1 ? m : command(m, words.subList(1, words.size()));
            }
        }
        throw new IllegalStateException("no command " + words);
    }

    private static Map<?, ?> option(Map<?, ?> command, String option) {
        String name = option.contains("=") ? option.substring(0, option.indexOf('=')) : option;
        for (Object o : (List<?>) command.get("options")) {
            Map<?, ?> m = (Map<?, ?>) o;
            if (((List<?>) m.get("names")).contains(name)) {
                return m;
            }
        }
        if (Operations.GLOBALS.contains(name) || name.equals("--read-only")) {
            return Map.of("label", "", "description", "");
        }
        throw new IllegalStateException("no option " + name);
    }
}
