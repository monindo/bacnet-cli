package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.output.Csv;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A file of points for {@code read --points}: CSV with the columns {@code object} and {@code property} (the property
 * is optional; a first line {@code object,property} is a header; {@code #} starts a comment), or YAML (a file that
 * ends with {@code .yaml} or {@code .yml}): a list where each item is an object, or a map with the keys
 * {@code object} and {@code property}. At most {@value Limits#MAX_POINTS} points, at most
 * {@value Limits#MAX_CONFIG_BYTES} bytes.
 */
public final class PointsFile {

    /**
     * One point of the file.
     *
     * @param object the object, as written
     * @param property the property, as written, or empty for Present_Value
     * @param where the file and the line, for the messages
     */
    public record Point(String object, Optional<String> property, String where) {
    }

    private PointsFile() {
    }

    /**
     * Reads a points file.
     *
     * @param file the file
     * @return the points, in the order of the file
     * @throws CliException with {@link ExitCode#USAGE} if the file cannot be read, or is not valid
     */
    public static List<Point> read(Path file) {
        String text;
        try {
            text = SecureFiles.read(file, Limits.MAX_CONFIG_BYTES);
        } catch (NoSuchFileException e) {
            throw new CliException(ExitCode.USAGE, "--points: no file " + file);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "--points: " + file + " cannot be read: "
                    + Text.oneLine(e.getMessage()));
        }
        Path fileName = file.getFileName();
        String name = fileName == null ? "" : Ascii.lower(fileName.toString());
        List<Point> points = name.endsWith(".yaml") || name.endsWith(".yml") ? yaml(text, file.toString())
                : csv(text, file.toString());
        if (points.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--points: " + file + " has no point");
        }
        return points;
    }

    private static List<Point> csv(String text, String file) {
        List<Point> points = new ArrayList<>();
        int n = 0;
        for (String line : text.split("\r?\n", -1)) {
            n++;
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            List<String> f;
            try {
                f = Csv.parse(l);
            } catch (IllegalArgumentException e) {
                throw new CliException(ExitCode.USAGE, file + ":" + n + ": " + e.getMessage());
            }
            if (points.isEmpty() && Ascii.equalsIgnoreCase(f.get(0), "object")) {
                continue;
            }
            if (f.size() > 2 || f.get(0).isEmpty()) {
                throw new CliException(ExitCode.USAGE, file + ":" + n + ": give an object and a property; quote an "
                        + "object that has a comma (\"analog-input,1\"), or write ai:1");
            }
            add(points, new Point(f.get(0), f.size() == 2 && !f.get(1).isEmpty() ? Optional.of(f.get(1))
                    : Optional.empty(), file + ":" + n));
        }
        return points;
    }

    private static List<Point> yaml(String text, String file) {
        List<Point> points = new ArrayList<>();
        for (Yaml.YamlValue item : Yaml.readList(text, file)) {
            if (item.isMap()) {
                Yaml.YamlMap m = item.map();
                String object = m.text("object").orElseThrow(() -> m.error("a point needs the key 'object'"));
                Optional<String> property = m.text("property");
                m.noOtherKeys();
                add(points, new Point(object, property, item.where()));
            } else {
                add(points, new Point(item.text(), Optional.empty(), item.where()));
            }
        }
        return points;
    }

    private static void add(List<Point> points, Point p) {
        if (points.size() == Limits.MAX_POINTS) {
            throw new CliException(ExitCode.USAGE, p.where() + ": more than " + Limits.MAX_POINTS + " points: split "
                    + "the file");
        }
        points.add(p);
    }
}
