package com.monindo.protocol.bacnet.cli.command;

import java.util.List;
import java.util.stream.Collectors;

/** The Markdown command reference, written from the description of the command tree. */
final class ReferencePage {

    private ReferencePage() {
    }

    /** The page: one section for each command, then the exit codes. */
    static String render(Description.Cli cli) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Command reference\n\n");
        sb.append("This page lists every command of `bacnet`, its options and its output formats, and the exit codes.\n");
        sb.append("`bacnet describe` gives the same content in JSON, for programs and agents.\n");
        sb.append("`bacnet describe --output md` writes this page.\n");
        section(sb, cli.root());
        sb.append("\n## Exit codes\n\n");
        sb.append("| Code | Name | Meaning |\n|---|---|---|\n");
        for (Description.Exit e : cli.exitCodes()) {
            sb.append("| ").append(e.code()).append(" | `").append(e.name()).append("` | ").append(cell(e.meaning()))
                    .append(" |\n");
        }
        return sb.toString();
    }

    /** The page of the limits and defaults. */
    static String limits(Description.Cli cli) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Limits\n\n");
        sb.append("This page lists the limits of `bacnet` and their defaults. A command that reaches a limit says so: it\n");
        sb.append("does not cut a result without a message. Where a range is given, an option can change the limit.\n");
        sb.append("`bacnet describe` gives the same table in JSON. `bacnet describe --output md --page limits` writes this\n");
        sb.append("page.\n\n");
        sb.append("| Item | Default | Range |\n|---|---|---|\n");
        for (var r : cli.limits()) {
            sb.append("| ").append(cell(r.item())).append(" | ").append(cell(r.defaultValue())).append(" | ")
                    .append(r.range().isEmpty() ? "fixed" : cell(r.range())).append(" |\n");
        }
        return sb.toString();
    }

    /** The page of the short forms of object types and properties. */
    static String names(Description.Cli cli) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Short names\n\n");
        sb.append("This page lists the short forms that the commands accept for object types and properties. The letter\n");
        sb.append("case does not matter. `bacnet describe` gives the same lists in JSON.\n");
        sb.append("`bacnet describe --output md --page names` writes this page.\n\n");
        sb.append("## Object types\n\n");
        sb.append("An object is the type and the instance: `analog-input,1`, `analog-input:1`, `ai:1`, `AI1` or `0,1`. It\n");
        sb.append("can also be the Object_Name of the object, in quotes when it has spaces.\n\n");
        sb.append("| Short form | Object type |\n|---|---|\n");
        cli.objectTypes().forEach((k, v) -> sb.append("| `").append(k).append("` | `").append(v).append("` |\n"));
        sb.append("\n## Properties\n\n");
        sb.append("A property is its standard name (`present-value`), a short form below, or its number.\n\n");
        sb.append("| Short form | Property |\n|---|---|\n");
        cli.properties().forEach((k, v) -> sb.append("| `").append(k).append("` | `").append(v).append("` |\n"));
        return sb.toString();
    }

    private static void section(StringBuilder sb, Description.Command c) {
        sb.append("\n## `").append(c.path()).append("`\n\n");
        sb.append(c.description()).append("\n\n");
        sb.append("```text\n").append(c.usage()).append("\n```\n");
        if (!c.outputs().isEmpty()) {
            sb.append("\nOutput formats: ").append(code(c.outputs())).append('.');
            if (c.schema() != null) {
                sb.append(" JSON schema: `").append(c.schema()).append("`.");
            }
            sb.append('\n');
        }
        if (!c.parameters().isEmpty()) {
            sb.append("\n| Parameter | Description |\n|---|---|\n");
            for (Description.Param p : c.parameters()) {
                sb.append("| `").append(p.label()).append('`').append(p.required() ? "" : " (optional)")
                        .append(" | ").append(cell(p.description())).append(" |\n");
            }
        }
        if (!c.options().isEmpty()) {
            sb.append("\n| Option | Value | Description |\n|---|---|---|\n");
            for (Description.Opt o : c.options()) {
                sb.append("| ").append(code(o.names())).append(" | ").append(value(o)).append(" | ")
                        .append(cell(description(o))).append(" |\n");
            }
        }
        for (Description.Command sub : c.commands()) {
            section(sb, sub);
        }
    }

    private static String value(Description.Opt o) {
        if (o.label() == null) {
            return "";
        }
        String label = "`" + o.label() + "`";
        return o.values().isEmpty() ? label : label + ": " + code(o.values());
    }

    private static String description(Description.Opt o) {
        StringBuilder sb = new StringBuilder(o.description());
        if (o.defaultValue() != null) {
            sb.append(" Default: `").append(o.defaultValue()).append("`.");
        }
        if (o.global()) {
            sb.append(" Global: it applies to every command.");
        }
        return sb.toString();
    }

    private static String code(List<String> words) {
        return words.stream().map(w -> "`" + w + "`").collect(Collectors.joining(", "));
    }

    private static String cell(String text) {
        return text.replace("|", "\\|");
    }
}
