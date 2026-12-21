package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import java.util.List;
import picocli.CommandLine.Command;

/** {@code bacnet ede}: the group of the EDE commands. */
@Command(name = "ede", description = "Write and check EDE files: the point lists of BACnet devices, in CSV.")
public final class EdeCommand extends BaseCommand {

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public EdeCommand(Context context) {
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
        throw new CliException(ExitCode.USAGE, "bacnet ede needs a command: export or check");
    }
}
