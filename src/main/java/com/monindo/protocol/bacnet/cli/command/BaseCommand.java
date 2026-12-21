package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.Context;
import java.util.concurrent.Callable;
import picocli.CommandLine.Mixin;

/** What each command of the network shares: the run, and the {@code --help} option. */
abstract class BaseCommand implements Callable<Integer>, Documented {

    /** The run. */
    final Context context;

    @Mixin
    private HelpOption help;

    BaseCommand(Context context) {
        this.context = context;
    }
}
