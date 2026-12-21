package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads the values of the replay generator from a file of {@code bacnet trend --output csv}. */
public final class Replay {

    /** The largest file: 64 MiB. */
    static final int MAX_BYTES = 64 << 20;
    /** The most values. */
    public static final int MAX_VALUES = 1_000_000;
    /** The header line of the file. */
    static final String HEADER = "time,kind,value,flags";

    private Replay() {
    }

    /**
     * The values of the file: the {@code value} column of each {@code value} row that is a finite number.
     *
     * @param file the file
     * @return the values, in order, at least one, at most {@value #MAX_VALUES}
     * @throws CliException with {@link ExitCode#USAGE} when the file cannot be read, is not a file of
     *         {@code bacnet trend}, or has no value
     */
    public static List<Double> values(Path file) {
        String text;
        try {
            text = SecureFiles.read(file, MAX_BYTES);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "--generator: " + file + " cannot be read: "
                    + Text.oneLine(e.getMessage()));
        }
        List<String> lines = text.lines().toList();
        if (lines.isEmpty() || !lines.get(0).strip().equals(HEADER)) {
            throw new CliException(ExitCode.USAGE, "--generator: " + file + " is not a file of 'bacnet trend "
                    + "--output csv': its first line is not " + HEADER);
        }
        List<Double> out = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            String[] cells = line.split(",", -1);
            if (cells.length < 3 || !cells[1].equals("value")) {
                continue;
            }
            try {
                double v = Double.parseDouble(cells[2]);
                if (Double.isFinite(v)) {
                    out.add(v);
                }
            } catch (NumberFormatException e) {
                // a value that is not a number, such as a binary state, is left out
            }
            if (out.size() >= MAX_VALUES) {
                break;
            }
        }
        if (out.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "--generator: " + file + " has no numeric value");
        }
        return List.copyOf(out);
    }
}
