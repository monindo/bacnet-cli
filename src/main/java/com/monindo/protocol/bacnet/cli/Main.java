package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.cli.command.AckCommand;
import com.monindo.protocol.bacnet.cli.command.AlarmsCommand;
import com.monindo.protocol.bacnet.cli.command.AuditCommand;
import com.monindo.protocol.bacnet.cli.command.AuditHealthCommand;
import com.monindo.protocol.bacnet.cli.command.AuditOverridesCommand;
import com.monindo.protocol.bacnet.cli.command.AuditNotifyCommand;
import com.monindo.protocol.bacnet.cli.command.AuditQueryCommand;
import com.monindo.protocol.bacnet.cli.command.AuthTokenCommand;
import com.monindo.protocol.bacnet.cli.command.BackupCommand;
import com.monindo.protocol.bacnet.cli.command.BbmdCommand;
import com.monindo.protocol.bacnet.cli.command.CheckoutCommand;
import com.monindo.protocol.bacnet.cli.command.CompleteCommand;
import com.monindo.protocol.bacnet.cli.command.CompletionCommand;
import com.monindo.protocol.bacnet.cli.command.CreateCommand;
import com.monindo.protocol.bacnet.cli.command.DccCommand;
import com.monindo.protocol.bacnet.cli.command.DeleteCommand;
import com.monindo.protocol.bacnet.cli.command.DescribeCommand;
import com.monindo.protocol.bacnet.cli.command.DiffCommand;
import com.monindo.protocol.bacnet.cli.command.DiscoverCommand;
import com.monindo.protocol.bacnet.cli.command.DoctorCommand;
import com.monindo.protocol.bacnet.cli.command.EdeCheckCommand;
import com.monindo.protocol.bacnet.cli.command.EdeCommand;
import com.monindo.protocol.bacnet.cli.command.EdeDiffCommand;
import com.monindo.protocol.bacnet.cli.command.EdeExportCommand;
import com.monindo.protocol.bacnet.cli.command.EnrollmentsCommand;
import com.monindo.protocol.bacnet.cli.command.EpicsCommand;
import com.monindo.protocol.bacnet.cli.command.EventLogCommand;
import com.monindo.protocol.bacnet.cli.command.FileCommand;
import com.monindo.protocol.bacnet.cli.command.LifeSafetyCommand;
import com.monindo.protocol.bacnet.cli.command.ListenCommand;
import com.monindo.protocol.bacnet.cli.command.McpCommand;
import com.monindo.protocol.bacnet.cli.command.ObjectsCommand;
import com.monindo.protocol.bacnet.cli.command.PingCommand;
import com.monindo.protocol.bacnet.cli.command.PriorityCommand;
import com.monindo.protocol.bacnet.cli.command.PrivateTransferCommand;
import com.monindo.protocol.bacnet.cli.command.ProbeCommand;
import com.monindo.protocol.bacnet.cli.command.ProbeWriteCommand;
import com.monindo.protocol.bacnet.cli.command.PropsCommand;
import com.monindo.protocol.bacnet.cli.command.ReadCommand;
import com.monindo.protocol.bacnet.cli.command.RecipientsCommand;
import com.monindo.protocol.bacnet.cli.command.ReinitCommand;
import com.monindo.protocol.bacnet.cli.command.RelinquishCommand;
import com.monindo.protocol.bacnet.cli.command.RestoreCommand;
import com.monindo.protocol.bacnet.cli.command.RoutersCommand;
import com.monindo.protocol.bacnet.cli.command.ScCommand;
import com.monindo.protocol.bacnet.cli.command.ScheduleCommand;
import com.monindo.protocol.bacnet.cli.command.ServeCommand;
import com.monindo.protocol.bacnet.cli.command.SimCommand;
import com.monindo.protocol.bacnet.cli.command.SiteCommand;
import com.monindo.protocol.bacnet.cli.command.SkillsCommand;
import com.monindo.protocol.bacnet.cli.command.SnapshotCommand;
import com.monindo.protocol.bacnet.cli.command.SurveyCommand;
import com.monindo.protocol.bacnet.cli.command.TextMessageCommand;
import com.monindo.protocol.bacnet.cli.command.TimeSyncCommand;
import com.monindo.protocol.bacnet.cli.command.TrendCommand;
import com.monindo.protocol.bacnet.cli.command.UiCommand;
import com.monindo.protocol.bacnet.cli.command.UndoCommand;
import com.monindo.protocol.bacnet.cli.command.VersionCommand;
import com.monindo.protocol.bacnet.cli.command.WatchCommand;
import com.monindo.protocol.bacnet.cli.command.WhoAmICommand;
import com.monindo.protocol.bacnet.cli.command.WhoHasCommand;
import com.monindo.protocol.bacnet.cli.command.WriteCommand;
import com.monindo.protocol.bacnet.cli.command.WriteGroupCommand;
import com.monindo.protocol.bacnet.cli.command.YouAreCommand;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import picocli.CommandLine;

/** The entry point of the {@code bacnet} command. */
public final class Main {

    private Main() {
    }

    /**
     * Runs one command and exits with its exit code. This is the only call of {@code System.exit} in the CLI (D-56):
     * the exit code is the result of a command line.
     *
     * @param args the arguments of the command line
     */
    public static void main(String[] args) {
        PrintWriter out = writer(System.out);
        PrintWriter err = writer(System.err);
        int code = run(args, out, err, System.console() != null);
        out.flush();
        err.flush();
        System.exit(code);
    }

    /**
     * Runs one command.
     *
     * @param args the arguments of the command line
     * @param out where the data goes
     * @param err where the diagnostics go
     * @param terminal whether a person reads the output: the default output format follows it
     * @return the exit code, one of {@link ExitCode}
     */
    public static int run(String[] args, PrintWriter out, PrintWriter err, boolean terminal) {
        return run(args, out, err, terminal, Host.system());
    }

    /**
     * Runs one command on a host.
     *
     * @param args the arguments of the command line
     * @param out where the data goes
     * @param err where the diagnostics go
     * @param terminal whether a person reads the output: the default output format follows it
     * @param host the computer: environment, terminal, network, clock
     * @return the exit code, one of {@link ExitCode}
     */
    public static int run(String[] args, PrintWriter out, PrintWriter err, boolean terminal, Host host) {
        RootCommand root = new RootCommand();
        try (Context context = new Context(out, err, terminal, root, host)) {
            return commandLine(context, root).execute(args);
        }
    }

    /** The command tree, with its output streams and failure handlers. */
    static CommandLine commandLine(PrintWriter out, PrintWriter err, boolean terminal) {
        RootCommand root = new RootCommand();
        return commandLine(new Context(out, err, terminal, root, Host.system()), root);
    }

    /** The command tree of a context, with its output streams and failure handlers. */
    static CommandLine commandLine(Context context, RootCommand root) {
        PrintWriter out = context.outWriter();
        PrintWriter err = context.errWriter();
        CommandLine cl = new CommandLine(root);
        cl.addSubcommand(new DoctorCommand(context));
        cl.addSubcommand(new DiscoverCommand(context));
        cl.addSubcommand(new WhoHasCommand(context));
        cl.addSubcommand(new PingCommand(context));
        cl.addSubcommand(new ReadCommand(context));
        cl.addSubcommand(new PropsCommand(context));
        cl.addSubcommand(new ObjectsCommand(context));
        cl.addSubcommand(new PriorityCommand(context));
        cl.addSubcommand(new WriteCommand(context));
        cl.addSubcommand(new RelinquishCommand(context));
        cl.addSubcommand(new WriteGroupCommand(context));
        cl.addSubcommand(new WatchCommand(context));
        cl.addSubcommand(new RoutersCommand(context));
        cl.addSubcommand(new CommandLine(new BbmdCommand(context))
                .addSubcommand(new BbmdCommand.Show(context))
                .addSubcommand(new BbmdCommand.Add(context))
                .addSubcommand(new BbmdCommand.Remove(context))
                .addSubcommand(new BbmdCommand.SetTable(context))
                .addSubcommand(new BbmdCommand.Unregister(context))
                .addSubcommand(new BbmdCommand.Run(context)));
        cl.addSubcommand(new CommandLine(new ScCommand(context))
                .addSubcommand(new ScCommand.Hub(context))
                .addSubcommand(new ScCommand.Cert(context)));
        cl.addSubcommand(new TrendCommand(context));
        cl.addSubcommand(new EventLogCommand(context));
        cl.addSubcommand(new AlarmsCommand(context));
        cl.addSubcommand(new AckCommand(context));
        cl.addSubcommand(new ListenCommand(context));
        cl.addSubcommand(new LifeSafetyCommand(context));
        cl.addSubcommand(new TextMessageCommand(context));
        cl.addSubcommand(new PrivateTransferCommand(context));
        cl.addSubcommand(new WhoAmICommand(context));
        cl.addSubcommand(new YouAreCommand(context));
        cl.addSubcommand(new AuditQueryCommand(context));
        cl.addSubcommand(new AuditNotifyCommand(context));
        cl.addSubcommand(new AuthTokenCommand(context));
        cl.addSubcommand(new CommandLine(new RecipientsCommand(context))
                .addSubcommand(new RecipientsCommand.Show(context))
                .addSubcommand(new RecipientsCommand.Add(context))
                .addSubcommand(new RecipientsCommand.Remove(context))
                .addSubcommand(new RecipientsCommand.Subscribe(context))
                .addSubcommand(new RecipientsCommand.Unsubscribe(context)));
        cl.addSubcommand(new EnrollmentsCommand(context));
        cl.addSubcommand(new CommandLine(new ScheduleCommand(context))
                .addSubcommand(new ScheduleCommand.Show(context))
                .addSubcommand(new ScheduleCommand.Set(context)));
        cl.addSubcommand(new CommandLine(new FileCommand(context))
                .addSubcommand(new FileCommand.Get(context))
                .addSubcommand(new FileCommand.Put(context)));
        cl.addSubcommand(new CreateCommand(context));
        cl.addSubcommand(new DeleteCommand(context));
        cl.addSubcommand(new TimeSyncCommand(context));
        cl.addSubcommand(new DccCommand(context));
        cl.addSubcommand(new ReinitCommand(context));
        cl.addSubcommand(new CommandLine(new AuditCommand(context))
                .addSubcommand(new AuditCommand.Log(context))
                .addSubcommand(new AuditOverridesCommand(context))
                .addSubcommand(new AuditHealthCommand(context)));
        cl.addSubcommand(new SurveyCommand(context));
        cl.addSubcommand(new SnapshotCommand(context));
        cl.addSubcommand(new DiffCommand(context));
        cl.addSubcommand(new EpicsCommand(context));
        cl.addSubcommand(new CheckoutCommand(context));
        cl.addSubcommand(new ProbeCommand(context));
        cl.addSubcommand(new ProbeWriteCommand(context));
        cl.addSubcommand(new BackupCommand(context));
        cl.addSubcommand(new RestoreCommand(context));
        cl.addSubcommand(new UndoCommand(context));
        cl.addSubcommand(new CommandLine(new EdeCommand(context))
                .addSubcommand(new EdeExportCommand(context))
                .addSubcommand(new EdeCheckCommand(context))
                .addSubcommand(new EdeDiffCommand(context)));
        cl.addSubcommand(new SimCommand(context));
        cl.addSubcommand(new ServeCommand(context));
        cl.addSubcommand(new McpCommand(context));
        cl.addSubcommand(new UiCommand(context));
        cl.addSubcommand(new CommandLine(new SiteCommand(context))
                .addSubcommand(new SiteCommand.Add(context))
                .addSubcommand(new SiteCommand.ListSites(context))
                .addSubcommand(new SiteCommand.Show(context))
                .addSubcommand(new SiteCommand.Use(context))
                .addSubcommand(new SiteCommand.Remove(context)));
        cl.addSubcommand(new CommandLine(new SkillsCommand(context))
                .addSubcommand(new SkillsCommand.ListSkills(context))
                .addSubcommand(new SkillsCommand.Show(context))
                .addSubcommand(new SkillsCommand.Install(context))
                .addSubcommand(new SkillsCommand.Update(context))
                .addSubcommand(new SkillsCommand.Remove(context)));
        cl.addSubcommand(new CompletionCommand(context));
        cl.addSubcommand(new CompleteCommand(context));
        cl.addSubcommand(new DescribeCommand(context));
        cl.addSubcommand(new VersionCommand(context));
        // @Name is a device: an argument never names a file of arguments. Set after the subcommands, for all of them.
        cl.setExpandAtFiles(false);
        cl.setOut(out);
        cl.setErr(err);
        cl.setParameterExceptionHandler(Failures::usage);
        cl.setExecutionExceptionHandler(Failures::execution);
        return cl;
    }

    private static PrintWriter writer(PrintStream stream) {
        return new PrintWriter(new OutputStreamWriter(stream, stream.charset()), true);
    }
}
