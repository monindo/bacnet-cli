package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.RootCommand;
import java.util.List;

/** Opens the package-private parts of {@link McpCommand} to the tests of the package {@code mcp}. */
public final class McpCommandAccess {

    private McpCommandAccess() {
    }

    /** The global options that each tool call keeps. */
    public static List<String> globals(RootCommand root) {
        return McpCommand.globals(root);
    }
}
