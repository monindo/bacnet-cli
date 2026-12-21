package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.RootCommand;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Dirs;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.config.ProfileText;
import com.monindo.protocol.bacnet.cli.config.Profiles;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet site}: the site profiles. */
@Command(name = "site", description = "Manage the site profiles: the network settings, the safety settings and the "
        + "aliases of a site, in a YAML file of the configuration directory.")
public final class SiteCommand extends BaseCommand {

    /** The schema of the JSON output of {@code add}, {@code use} and {@code remove}. */
    public static final String SCHEMA = "bacnet-cli/site/1";
    /** The schema of the JSON output of {@code site list}. */
    public static final String LIST_SCHEMA = "bacnet-cli/site-list/1";
    /** The schema of the JSON output of {@code site show}. */
    public static final String SHOW_SCHEMA = "bacnet-cli/site-show/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public SiteCommand(Context context) {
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
        throw new CliException(ExitCode.USAGE, "bacnet site needs a command: add, list, show, use or remove");
    }

    private static Profiles profiles(Context context) {
        return new Profiles(Dirs.of(context.host()));
    }

    /** Refuses a change of a read-only profile: only an edit of its file removes the lock. */
    private static void refuseReadOnly(Profiles profiles, String name, String what) {
        SiteProfile p;
        try {
            p = profiles.load(name);
        } catch (CliException e) {
            return;
        }
        if (p.readOnly()) {
            throw new CliException(ExitCode.REFUSED, "the site profile '" + name + "' is read-only: " + what + " is "
                    + "refused; only an edit of " + profiles.file(name) + " changes it");
        }
    }

    private static void done(Context context, OutputFormat format, String action, String name, Path file,
            String message) {
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("action", action);
            doc.put("site", name);
            doc.put("file", file.toString());
            context.println(Json.write(doc, true));
        } else {
            context.println(message);
        }
    }

    /** {@code bacnet site add}. */
    @Command(name = "add", description = "Write a site profile from the global options given with it: --bind, "
            + "--port, --broadcast, --bbmd, --ttl, --sc-profile, --timeout, --retries and --read-only. With "
            + "--sc-profile, the profile gets the BACnet/SC settings with absolute paths, and a device UUID that it "
            + "keeps. The file has mode 0600. A read-only profile is never written over.")
    public static final class Add extends BaseCommand {

        @Parameters(index = "0", paramLabel = "NAME",
                description = "The name of the site: letters, digits, '.', '-' and '_', at most 64 characters.")
        private String name;

        @Option(names = "--default-priority", paramLabel = "N",
                description = "The write priority of the site when --priority is not given, 1 to 16.")
        private Integer defaultPriority;

        @Option(names = "--force", description = "Write over the profile when it exists and is not read-only.")
        private boolean force;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Add(Context context) {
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
        public Integer call() throws IOException {
            OutputFormat format = context.format("site add", OUTPUTS);
            Profiles profiles = profiles(context);
            Path file = profiles.file(name);
            if (Files.exists(file)) {
                refuseReadOnly(profiles, name, "writing over it");
                if (!force) {
                    throw new CliException(ExitCode.USAGE, "the site profile '" + name + "' exists: give --force to "
                            + "write over it");
                }
            }
            String text = text(context.options()).text();
            SiteProfile.parse(name, text, file.toString());
            SecureFiles.write(file, text);
            done(context, format, "add", name, file, "site '" + name + "' written to " + file
                    + (profiles.defaultSite().isEmpty() ? ". Make it the default: bacnet site use " + name : ""));
            return ExitCode.SUCCESS.code();
        }

        private ProfileText text(RootCommand o) {
            Optional<SiteProfile.Network> network = Optional.empty();
            if (o.bind() != null || o.port() != null || o.broadcast() != null) {
                if (o.bind() != null) {
                    Addresses.literal(o.bind(), "--bind");
                }
                if (o.broadcast() != null) {
                    Addresses.literalWithPort(o.broadcast(), "--broadcast");
                }
                if (o.port() != null && (o.port() < 0 || o.port() > 65_535)) {
                    throw new CliException(ExitCode.USAGE, "--port: must be 0 to 65535");
                }
                network = Optional.of(new SiteProfile.Network(Optional.ofNullable(o.bind()),
                        o.port() == null ? OptionalInt.empty() : OptionalInt.of(o.port()),
                        Optional.ofNullable(o.broadcast()), Optional.empty()));
            }
            Optional<SiteProfile.ForeignDeviceSettings> fd = Optional.empty();
            if (o.bbmd() != null) {
                Addresses.socket(o.bbmd(), NetworkSettings.DEFAULT_PORT, "--bbmd");
                int ttl = o.ttl() == null ? Limits.DEFAULT_TTL : o.ttl();
                if (ttl < Limits.MIN_TTL || ttl > Limits.MAX_TTL) {
                    throw new CliException(ExitCode.USAGE, "--ttl: must be " + Limits.MIN_TTL + " to "
                            + Limits.MAX_TTL + " seconds");
                }
                fd = Optional.of(new SiteProfile.ForeignDeviceSettings(o.bbmd(), ttl));
            } else if (o.ttl() != null) {
                throw new CliException(ExitCode.USAGE, "--ttl goes with --bbmd");
            }
            Optional<SiteProfile.ScSettings> sc = Optional.empty();
            if (o.scProfile() != null) {
                Path f = Path.of(o.scProfile()).toAbsolutePath();
                String text;
                try {
                    text = SecureFiles.read(f, Limits.MAX_CONFIG_BYTES);
                } catch (NoSuchFileException e) {
                    throw new CliException(ExitCode.USAGE, "--sc-profile: no file " + f);
                } catch (IOException e) {
                    throw new CliException(ExitCode.USAGE, "--sc-profile: " + f + " cannot be read: "
                            + Text.oneLine(e.getMessage()));
                }
                Path parent = f.toAbsolutePath().getParent();
                Path base = parent == null ? f.toAbsolutePath() : parent;
                sc = Optional.of(ProfileText.absolute(SiteProfile.parseSecureConnect(text, f.toString()), base));
            }
            Optional<Duration> timeout = Optional.empty();
            if (o.timeout() != null) {
                Duration t = Durations.parse(o.timeout()).filter(d -> Durations.within(d, Limits.MIN_TIMEOUT,
                        Limits.MAX_TIMEOUT)).orElseThrow(() -> new CliException(ExitCode.USAGE,
                        "--timeout: must be 100ms to 60s"));
                timeout = Optional.of(t);
            }
            if (o.retries() != null && (o.retries() < 0 || o.retries() > Limits.MAX_RETRIES)) {
                throw new CliException(ExitCode.USAGE, "--retries: must be 0 to " + Limits.MAX_RETRIES);
            }
            if (defaultPriority != null && (defaultPriority < 1 || defaultPriority > 16)) {
                throw new CliException(ExitCode.USAGE, "--default-priority: must be 1 to 16");
            }
            return new ProfileText(name, network, fd, sc, timeout,
                    o.retries() == null ? OptionalInt.empty() : OptionalInt.of(o.retries()), o.readOnly(),
                    defaultPriority == null ? OptionalInt.empty() : OptionalInt.of(defaultPriority));
        }
    }

    /** {@code bacnet site list}. */
    @Command(name = "list", description = "List the site profiles, and the default site.")
    public static final class ListSites extends BaseCommand {

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public ListSites(Context context) {
            super(context);
        }

        @Override
        public List<OutputFormat> outputs() {
            return OUTPUTS;
        }

        @Override
        public String schema() {
            return LIST_SCHEMA;
        }

        @Override
        public Integer call() throws IOException {
            OutputFormat format = context.format("site list", OUTPUTS);
            Profiles profiles = profiles(context);
            List<String> names = profiles.names();
            Optional<String> chosen = profiles.defaultSite();
            if (format == OutputFormat.JSON) {
                List<Object> sites = new ArrayList<>();
                for (String n : names) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", n);
                    m.put("default", chosen.filter(n::equals).isPresent());
                    m.put("file", profiles.file(n).toString());
                    sites.add(m);
                }
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", LIST_SCHEMA);
                doc.put("default", chosen.orElse(null));
                doc.put("sites", sites);
                context.println(Json.write(doc, true));
            } else {
                Table t = new Table("SITE", "DEFAULT", "FILE");
                for (String n : names) {
                    t.row(n, chosen.filter(n::equals).isPresent() ? "yes" : "", profiles.file(n));
                }
                context.print(t.render());
                if (names.isEmpty()) {
                    context.note("no site profile: 'bacnet site add <name> --bind <address>' makes one");
                }
            }
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet site show}. */
    @Command(name = "show", description = "Show the settings of a site profile: the default site when no name is "
            + "given.")
    public static final class Show extends BaseCommand {

        @Parameters(index = "0", arity = "0..1", paramLabel = "NAME", description = "The name of the site.")
        private String name;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Show(Context context) {
            super(context);
        }

        @Override
        public List<OutputFormat> outputs() {
            return OUTPUTS;
        }

        @Override
        public String schema() {
            return SHOW_SCHEMA;
        }

        @Override
        public Integer call() {
            OutputFormat format = context.format("site show", OUTPUTS);
            Profiles profiles = profiles(context);
            String n = Optional.ofNullable(name).or(profiles::defaultSite).orElseThrow(() -> new CliException(
                    ExitCode.USAGE, "give the name of the site: there is no default site"));
            SiteProfile p = profiles.load(n);
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SHOW_SCHEMA);
            doc.put("name", n);
            doc.put("file", profiles.file(n).toString());
            doc.put("default", profiles.defaultSite().filter(n::equals).isPresent());
            doc.put("readOnly", p.readOnly());
            doc.put("defaultPriority", p.defaultPriority().isPresent() ? p.defaultPriority().getAsInt() : null);
            doc.put("network", p.network().map(net -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("bind", net.bind().orElse(null));
                m.put("port", net.port().isPresent() ? net.port().getAsInt() : null);
                m.put("broadcast", net.broadcast().orElse(null));
                m.put("multicast", net.multicast().orElse(null));
                return m;
            }).orElse(null));
            doc.put("foreignDevice", p.foreignDevice().map(f -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("bbmd", f.bbmd());
                m.put("ttl", f.ttl());
                return m;
            }).orElse(null));
            doc.put("secureConnect", p.secureConnect().map(s -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("hubs", s.hubs());
                m.put("certificate", s.certificate());
                m.put("key", s.key());
                m.put("ca", s.ca());
                m.put("deviceUuid", s.deviceUuid().map(Object::toString).orElse(null));
                return m;
            }).orElse(null));
            doc.put("timeout", p.timeout().map(Durations::format).orElse(null));
            doc.put("retries", p.retries().isPresent() ? p.retries().getAsInt() : null);
            Map<String, Object> devices = new LinkedHashMap<>(p.deviceAliases());
            Map<String, Object> points = new LinkedHashMap<>();
            p.pointAliases().forEach((k, v) -> points.put(k, v.device() + " " + v.object()));
            doc.put("deviceAliases", devices);
            doc.put("pointAliases", points);
            if (format == OutputFormat.JSON) {
                context.println(Json.write(doc, true));
            } else {
                Table t = new Table("SETTING", "VALUE");
                flatten("", doc, t);
                context.print(t.render());
            }
            return ExitCode.SUCCESS.code();
        }

        private static void flatten(String prefix, Map<?, ?> map, Table t) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = prefix + e.getKey();
                if (key.equals("schema") || e.getValue() == null) {
                    continue;
                }
                if (e.getValue() instanceof Map<?, ?> m) {
                    flatten(key + ".", m, t);
                } else {
                    t.row(key, e.getValue());
                }
            }
        }
    }

    /** {@code bacnet site use}. */
    @Command(name = "use", description = "Make a site the default: the commands use it when --site and BACNET_SITE "
            + "are not given.")
    public static final class Use extends BaseCommand {

        @Parameters(index = "0", paramLabel = "NAME", description = "The name of the site.")
        private String name;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Use(Context context) {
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
        public Integer call() throws IOException {
            OutputFormat format = context.format("site use", OUTPUTS);
            Profiles profiles = profiles(context);
            profiles.load(name);
            profiles.setDefault(Optional.of(name));
            done(context, format, "use", name, profiles.file(name), "site '" + name + "' is the default");
            return ExitCode.SUCCESS.code();
        }
    }

    /** {@code bacnet site remove}. */
    @Command(name = "remove", description = "Delete a site profile. A read-only profile is not deleted: only an edit "
            + "of its file removes the lock.")
    public static final class Remove extends BaseCommand {

        @Parameters(index = "0", paramLabel = "NAME", description = "The name of the site.")
        private String name;

        /**
         * Makes the command.
         *
         * @param context the run
         */
        public Remove(Context context) {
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
        public Integer call() throws IOException {
            OutputFormat format = context.format("site remove", OUTPUTS);
            Profiles profiles = profiles(context);
            Path file = profiles.file(name);
            if (!Files.exists(file)) {
                throw new CliException(ExitCode.USAGE, "no site profile '" + name + "'");
            }
            refuseReadOnly(profiles, name, "deleting it");
            Files.delete(file);
            boolean wasDefault = profiles.defaultSite().filter(name::equals).isPresent();
            if (wasDefault) {
                profiles.setDefault(Optional.empty());
            }
            done(context, format, "remove", name, file, "site '" + name + "' deleted"
                    + (wasDefault ? "; there is no default site now" : ""));
            return ExitCode.SUCCESS.code();
        }
    }
}
