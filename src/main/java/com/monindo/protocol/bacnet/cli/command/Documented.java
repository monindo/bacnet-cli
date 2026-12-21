package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import java.util.List;

/** What {@code bacnet describe} says about a command beyond its options: its outputs. */
public interface Documented {

    /** The output formats of the command; the default follows the rule of the {@code --output} option. */
    List<OutputFormat> outputs();

    /** The schema of the JSON output, {@code bacnet-cli/<command>/<n>}, or {@code null} without JSON output. */
    String schema();
}
