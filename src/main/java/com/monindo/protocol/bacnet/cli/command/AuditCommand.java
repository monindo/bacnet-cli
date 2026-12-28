package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.safety.AuditTrail;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code bacnet audit}: the group of the audit commands. */
@Command(name = "audit", description = "Show the audit trail of the changes that this computer sent.")
public final class AuditCommand extends BaseCommand {

    /** The largest audit file that the commands read. */
    static final long MAX_FILE = Limits.AUDIT_BYTES + (1L << 20);
    /** The limits of one line of the audit trail. */
    static final JsonReader.Limits LINE = new JsonReader.Limits(256 * 1024, 16, 10_000, 64 * 1024);

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuditCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return List.of();
    }

    @Override
    public String schema() {
        return null;
    }

    @Override
    public Integer call() {
        throw new CliException(ExitCode.USAGE, "bacnet audit needs a command: log, overrides or health");
    }

    /**
     * The lines of the audit trail, oldest first.
     *
     * @param context the run
     * @param allFiles whether the old files are read too
     * @param skipped set at index 0 to the number of lines that are not valid
     * @return the lines
     * @throws CliException with {@link ExitCode#INTERNAL} when a file cannot be read or is too large
     */
    static List<Map<String, Object>> lines(Context context, boolean allFiles, int[] skipped) {
        Path dir = context.session().dirs().state();
        List<Path> files = new ArrayList<>();
        if (allFiles) {
            for (int i = Limits.AUDIT_FILES; i >= 1; i--) {
                files.add(dir.resolve("audit." + i + ".jsonl"));
            }
        }
        files.add(dir.resolve(AuditTrail.FILE));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Path f : files) {
            if (!Files.exists(f, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            List<String> text;
            try {
                if (Files.isSymbolicLink(f) || Files.size(f) > MAX_FILE) {
                    throw new CliException(ExitCode.INTERNAL, f + " is not a regular file of at most " + MAX_FILE
                            + " octets");
                }
                text = new String(Files.readAllBytes(f), StandardCharsets.UTF_8).lines().toList();
            } catch (IOException e) {
                throw new CliException(ExitCode.INTERNAL, f + " cannot be read: " + SecureFiles.reason(e));
            }
            for (String line : text) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    Map<String, Object> m = JsonReader.readObject(line, LINE);
                    if (!AuditTrail.SCHEMA.equals(m.get("schema"))) {
                        skipped[0]++;
                        continue;
                    }
                    out.add(m);
                } catch (JsonException e) {
                    skipped[0]++;
                }
            }
        }
        return out;
    }

    /** {@code bacnet audit log}: the lines of the audit trail. */
    @Command(name = "log", description = "Show the requests that changed a device, from the audit trail: one line "
            + "for each request, the last ones first in a table, in the order of the file in JSON.")
    public static final class Log extends BaseCommand {

        /** The schema of the JSON output. */
        public static final String SCHEMA = "bacnet-cli/audit-log/1";

        private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON,
                OutputFormat.JSONL);

        @Option(names = "--session", paramLabel = "ID", description = "Only the requests of this session.")
        private String session;

        @Option(names = "--last", paramLabel = "N",
                description = "The number of requests to show, the last ones, 1 to 10000. Default: 100.")
        private Integer last;

        @Option(names = "--all-files", description = "Read the old files of the audit trail too.")
        private boolean allFiles;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Log(Context context) {
            super(context);
        }

        @Override
        public List<OutputFormat> outputs() {
            return OUTPUTS;
        }

        @Override
        public String schema() {
            return SCHEMA;
        }

        @Override
        public Integer call() {
            OutputFormat format = context.format("audit log", OUTPUTS);
            int n = last == null ? 100 : last;
            if (n < 1 || n > Limits.AUDIT_ENTRIES) {
                throw new CliException(ExitCode.USAGE, "--last: must be 1 to " + Limits.AUDIT_ENTRIES);
            }
            int[] skipped = {0};
            List<Map<String, Object>> all = lines(context, allFiles, skipped);
            List<Map<String, Object>> chosen = all.stream()
                    .filter(m -> session == null || session.equals(m.get("session"))).toList();
            if (chosen.size() > n) {
                chosen = chosen.subList(chosen.size() - n, chosen.size());
            }
            if (skipped[0] > 0) {
                context.note("warning: " + skipped[0] + " lines of the audit trail are not valid and are left out");
            }
            if (format == OutputFormat.JSONL) {
                chosen.forEach(m -> context.println(Json.write(m, false)));
            } else if (format == OutputFormat.JSON) {
                Map<String, Object> doc = new java.util.LinkedHashMap<>();
                doc.put("schema", SCHEMA);
                doc.put("file", context.session().dirs().state().resolve(AuditTrail.FILE).toString());
                doc.put("entries", chosen);
                doc.put("skipped", skipped[0]);
                context.println(Json.write(doc, true));
            } else {
                Table t = new Table("TIME", "SESSION", "COMMAND", "DEVICE", "REQUEST", "RESULT");
                for (int i = chosen.size() - 1; i >= 0; i--) {
                    Map<String, Object> m = chosen.get(i);
                    t.row(text(m.get("time")), shortSession(text(m.get("session"))), text(m.get("command")),
                            text(m.get("device") != null ? m.get("device") : m.get("target")), Text.oneLine(request(m)), text(m.get("result")));
                }
                context.print(t.render());
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** What a line asked for, in a few words. */
    static String request(Map<String, Object> m) {
        if (m.get("service") != null) {
            return m.get("service") + (m.get("object") != null ? " " + m.get("object") : "");
        }
        String target = text(m.get("object")) + " " + text(m.get("property"))
                + (m.get("index") != null ? "[" + m.get("index") + "]" : "");
        Object sent = m.get("sent");
        String value = sent == null ? "null" : Json.write(sent, false);
        return (m.get("priority") != null ? target + " @" + m.get("priority") : target) + " = " + value;
    }

    private static String text(Object o) {
        return o == null ? "" : Text.oneLine(Objects.toString(o));
    }

    private static String shortSession(String s) {
        return s.length() > 8 ? s.substring(0, 8) : s;
    }
}
