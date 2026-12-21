package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.IVersionProvider;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;
import picocli.CommandLine.Spec;
import picocli.CommandLine.TypeConversionException;

/**
 * The root command {@code bacnet}, and the global options. Each global option applies to every command; picocli sets
 * the field of this object when the option is given after any command name. A field is {@code null} when its option
 * is not given, so that the environment and the site profile can give the value.
 */
@Command(name = "bacnet", mixinStandardHelpOptions = true, versionProvider = RootCommand.Versions.class,
        synopsisSubcommandLabel = "COMMAND",
        description = "Discover, read and write BACnet devices, be a device, simulate a site, and work with AI agents.")
public final class RootCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = {"-o", "--output"}, paramLabel = "FORMAT", scope = ScopeType.INHERIT,
            converter = RootCommand.FormatConverter.class,
            description = "Output format: table, json, jsonl, csv or md, as the command allows. "
                    + "Default: table on a terminal when the command has a table, else json.")
    private OutputFormat output;

    @Option(names = "--site", paramLabel = "NAME", scope = ScopeType.INHERIT,
            description = "The site profile to use. Default: the BACNET_SITE environment variable, else the site of "
                    + "'bacnet site use'.")
    private String site;

    @Option(names = "--bind", paramLabel = "ADDRESS", scope = ScopeType.INHERIT,
            description = "The local IP address of BACnet/IP or BACnet/IPv6; 0.0.0.0 is every interface and needs "
                    + "--broadcast. No default: without it and without a site profile, the command lists the "
                    + "interfaces and stops.")
    private String bind;

    @Option(names = "--port", paramLabel = "PORT", scope = ScopeType.INHERIT,
            description = "The local UDP port, 0 to 65535. Default: 47808, or the port of the site profile.")
    private Integer port;

    @Option(names = "--broadcast", paramLabel = "ADDRESS[:PORT]", scope = ScopeType.INHERIT,
            description = "The broadcast address, and the UDP port of broadcasts when it is not the local port. "
                    + "Default: the broadcast address of the interface.")
    private String broadcast;

    @Option(names = "--bbmd", paramLabel = "HOST[:PORT]", scope = ScopeType.INHERIT,
            description = "Register as a foreign device with this BBMD, to reach the devices of another subnet.")
    private String bbmd;

    @Option(names = "--ttl", paramLabel = "SECONDS", scope = ScopeType.INHERIT,
            description = "The time to live of the foreign-device registration, 30 to 65535 seconds; it is renewed at half. "
                    + "Default: 300.")
    private Integer ttl;

    @Option(names = "--sc-profile", paramLabel = "FILE", scope = ScopeType.INHERIT,
            description = "A YAML file with the BACnet/SC settings of the node (the secure-connect section of a site "
                    + "profile): the node connects to a hub in place of BACnet/IP.")
    private String scProfile;

    @Option(names = "--timeout", paramLabel = "DURATION", scope = ScopeType.INHERIT,
            description = "The APDU timeout, 100ms to 60s. Default: 3s, or the timeout of the site profile.")
    private String timeout;

    @Option(names = "--retries", paramLabel = "N", scope = ScopeType.INHERIT,
            description = "The retries of a confirmed request, 0 to 10. Default: 2.")
    private Integer retries;

    @Option(names = "--yes", scope = ScopeType.INHERIT,
            description = "Confirm the change without a question. Needed to change a device when no terminal can ask.")
    private boolean yes;

    @Option(names = "--dry-run", scope = ScopeType.INHERIT,
            description = "Show the requests that would change a device and the values before; send no change.")
    private boolean dryRun;

    @Option(names = "--read-only", scope = ScopeType.INHERIT,
            description = "Refuse every change, with exit code 5. Also BACNET_READ_ONLY=1, or read-only: true in the "
                    + "site profile.")
    private boolean readOnly;

    @Option(names = "--refresh", scope = ScopeType.INHERIT,
            description = "Do not use the cache of devices and object names; replace it with what the network gives.")
    private boolean refresh;

    @Option(names = "--anomaly-reports", scope = ScopeType.INHERIT,
            description = "Write a report of each protocol anomaly of a device on standard error, as one JSON line.")
    private boolean anomalyReports;

    @Option(names = "--verbose", scope = ScopeType.INHERIT,
            description = "Write each request and its time on standard error.")
    private boolean verbose;

    @Option(names = "--quiet", scope = ScopeType.INHERIT,
            description = "Write the data only: no notes and no warnings on standard error. Errors stay.")
    private boolean quiet;

    /** The output format given on the command line, or {@code null} when none was given. */
    public OutputFormat output() {
        return output;
    }

    /** {@code --site}, or {@code null}. */
    public String site() {
        return site;
    }

    /** {@code --bind}, or {@code null}. */
    public String bind() {
        return bind;
    }

    /** {@code --port}, or {@code null}. */
    public Integer port() {
        return port;
    }

    /** {@code --broadcast}, or {@code null}. */
    public String broadcast() {
        return broadcast;
    }

    /** {@code --bbmd}, or {@code null}. */
    public String bbmd() {
        return bbmd;
    }

    /** {@code --ttl}, or {@code null}. */
    public Integer ttl() {
        return ttl;
    }

    /** {@code --sc-profile}, or {@code null}. */
    public String scProfile() {
        return scProfile;
    }

    /** {@code --timeout}, or {@code null}. */
    public String timeout() {
        return timeout;
    }

    /** {@code --retries}, or {@code null}. */
    public Integer retries() {
        return retries;
    }

    /** Whether {@code --yes} was given. */
    public boolean yes() {
        return yes;
    }

    /** Whether {@code --dry-run} was given. */
    public boolean dryRun() {
        return dryRun;
    }

    /** Whether {@code --read-only} was given. */
    public boolean readOnly() {
        return readOnly;
    }

    /** Whether {@code --refresh} was given. */
    public boolean refresh() {
        return refresh;
    }

    /** Whether {@code --anomaly-reports} was given. */
    public boolean anomalyReports() {
        return anomalyReports;
    }

    /** Whether {@code --verbose} was given. */
    public boolean verbose() {
        return verbose;
    }

    /** Whether {@code --quiet} was given. */
    public boolean quiet() {
        return quiet;
    }

    /** Without a command: the usage on standard error, and a usage error. */
    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getErr());
        return ExitCode.USAGE.code();
    }

    /** The text of {@code bacnet --version}. */
    public static final class Versions implements IVersionProvider {

        /** Called by picocli. */
        public Versions() {
            // nothing to set
        }

        @Override
        public String[] getVersion() {
            return new String[] {"bacnet " + BuildInfo.load().cli()};
        }
    }

    /**
     * Reads an output format from its name on the command line, in lower case. It is here, and not in the output
     * package, because only the command packages are open to picocli.
     */
    public static final class FormatConverter implements ITypeConverter<OutputFormat> {

        /** Called by picocli. */
        public FormatConverter() {
            // nothing to set
        }

        @Override
        public OutputFormat convert(String value) {
            for (OutputFormat f : OutputFormat.values()) {
                if (f.label().equals(value)) {
                    return f;
                }
            }
            throw new TypeConversionException("expected one of " + Arrays.stream(OutputFormat.values())
                    .map(OutputFormat::label).collect(Collectors.joining(", ")) + " but was '" + value + "'");
        }
    }
}
