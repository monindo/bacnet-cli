package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.ede.Ede;
import com.monindo.protocol.bacnet.ede.EdeFile;
import com.monindo.protocol.bacnet.ede.EdeFormatException;
import com.monindo.protocol.bacnet.ede.EdeReadOptions;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeWarning;
import com.monindo.protocol.bacnet.server.EdeDevice;
import com.monindo.protocol.bacnet.server.EdeImport;
import com.monindo.protocol.bacnet.server.EdeImportException;
import com.monindo.protocol.bacnet.server.EdeImportIssue;
import com.monindo.protocol.bacnet.server.EdeImportOptions;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet ede check}: read an EDE set as {@code sim} does, and report what it would not keep. */
@Command(name = "check", description = "Check an EDE set: read its four files, then import it as bacnet sim does. "
        + "Report each warning of the reader, with its file, row and column, and each row or column that the import "
        + "does not keep. Exit code 0: the set is clean; 6: warnings or issues; 2: the set is refused.")
public final class EdeCheckCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/ede-check/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "DIR", description = "The directory of the EDE files.")
    private Path dir;

    @Parameters(index = "1", paramLabel = "PREFIX", description = "The prefix of the file names, as in PREFIX_EDE.csv.")
    private String prefix;

    @Option(names = "--charset", paramLabel = "NAME", description = "The character set of the files. Default: UTF-8.")
    private String charset;

    @Option(names = "--strict", description = "Refuse the set at the first row or column that cannot be kept.")
    private boolean strict;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EdeCheckCommand(Context context) {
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

    /** The character set of an option, UTF-8 when not given. */
    static Charset charset(String name) {
        if (name == null) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(name);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new CliException(ExitCode.USAGE, "--charset: '" + Text.escape(name) + "' is not a character set "
                    + "of this runtime");
        }
    }

    /**
     * Reads an EDE set.
     *
     * @throws CliException with {@link ExitCode#USAGE} if the set is refused or cannot be read
     */
    static EdeSet read(Path dir, String prefix, Charset charset, boolean strict) {
        try {
            EdeFile.EDE.fileName(prefix);
        } catch (IllegalArgumentException e) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(prefix) + "' is not an EDE prefix: "
                    + Text.oneLine(e.getMessage()));
        }
        if (!Files.isDirectory(dir)) {
            throw new CliException(ExitCode.USAGE, dir + " is not a directory");
        }
        try {
            return Ede.readSet(dir, prefix, EdeReadOptions.of(charset).withStrict(strict));
        } catch (EdeFormatException e) {
            String where = e.file() == null ? "" : e.file().fileName(prefix)
                    + (e.row() > 0 ? ", row " + e.row() : "") + (e.column() > 0 ? ", column " + e.column() : "")
                    + ": ";
            throw new CliException(ExitCode.USAGE, "the EDE set is refused: " + where + Text.oneLine(e.getMessage()));
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "the EDE set cannot be read: " + SecureFiles.reason(e));
        }
    }

    @Override
    public Integer call() {
        OutputFormat format = context.format("ede check", OUTPUTS);
        EdeSet set = read(dir, prefix, charset(charset), strict);
        List<EdeDevice> devices;
        try {
            devices = EdeImport.devices(set, EdeImportOptions.DEFAULT.withStrict(strict));
        } catch (EdeImportException e) {
            throw new CliException(ExitCode.USAGE, "the EDE set is refused: " + Text.oneLine(e.getMessage()));
        }
        List<EdeImportIssue> issues = new ArrayList<>();
        devices.forEach(d -> issues.addAll(d.issues()));
        boolean clean = set.warnings().isEmpty() && issues.isEmpty();
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("directory", dir.toString());
            doc.put("prefix", prefix);
            doc.put("result", clean ? "clean" : "issues");
            doc.put("points", set.document().points().size());
            List<Object> list = new ArrayList<>();
            for (EdeDevice d : devices) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", d.instance());
                m.put("name", d.name().orElse(null));
                m.put("objects", d.objects().size());
                m.put("issues", d.issues().size());
                list.add(m);
            }
            doc.put("devices", list);
            List<Object> warnings = new ArrayList<>();
            for (EdeWarning w : set.warnings()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("file", w.file().fileName(prefix));
                m.put("row", w.row());
                m.put("column", w.column());
                m.put("reason", w.reason());
                warnings.add(m);
            }
            doc.put("warnings", warnings);
            List<Object> found = new ArrayList<>();
            for (EdeImportIssue i : issues) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", i.deviceInstance());
                m.put("object", i.object().map(Values::object).orElse(null));
                m.put("column", i.column());
                m.put("reason", reason(i));
                found.add(m);
            }
            doc.put("issues", found);
            context.println(Json.write(doc, true));
        } else {
            for (EdeWarning w : set.warnings()) {
                context.println("warning: " + w.file().fileName(prefix) + ", row " + w.row() + ", column " + w.column()
                        + ": " + Text.oneLine(w.reason()));
            }
            for (EdeImportIssue i : issues) {
                context.println("issue: device " + i.deviceInstance()
                        + i.object().map(o -> ", " + Values.object(o)).orElse("") + ", column " + i.column() + ": "
                        + reason(i));
            }
            Table t = new Table("DEVICE", "NAME", "OBJECTS", "ISSUES");
            for (EdeDevice d : devices) {
                t.row(d.instance(), d.name().orElse(""), d.objects().size(), d.issues().size());
            }
            context.print(t.render());
            context.note(devices.size() + " devices, " + set.document().points().size() + " points, "
                    + set.warnings().size() + " warnings, " + issues.size() + " issues");
        }
        return clean ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    /** The reason of an issue, in the words of the JSON output: {@code duplicate-name}. */
    private static String reason(EdeImportIssue issue) {
        return issue.reason().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
