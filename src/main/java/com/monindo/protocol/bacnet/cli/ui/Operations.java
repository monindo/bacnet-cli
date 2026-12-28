package com.monindo.protocol.bacnet.cli.ui;

import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The operations of the page: a fixed table. Each operation is one command of the CLI with typed and bounded
 * arguments. The page sends the name of an operation and its arguments, never a command line and never a path. The
 * table is not the one of the MCP tools: an operation of the page is not a tool for an agent. Immutable.
 */
final class Operations {

    /** The most characters of a text argument. */
    static final int MAX_TEXT = 4096;
    /** The most items of a list. */
    static final int MAX_ITEMS = 256;
    /** The most files of a set. */
    static final int MAX_FILES = 1000;

    private static final Pattern DURATION = Pattern.compile("[0-9]{1,9}(ms|s|m|h|d)");
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z0-9_@%+=:,./-]+");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /** The type of an argument. */
    enum Kind {
        /** A text without control characters. */
        TEXT,
        /** A list of texts. */
        TEXTS,
        /** An integer. */
        INTEGER,
        /** A flag. */
        FLAG,
        /** A duration, such as {@code 3s}. */
        DURATION,
        /** One of the choices. */
        CHOICE,
        /** A file: an upload, a result of a job, or a kept file. */
        FILE,
        /** One or more files, one option for each. */
        FILES,
        /** Several files that go together, in one directory. */
        SET,
        /** The files of an EDE set: the command gets the path of the main one. */
        EDE,
        /** The name of a directory that stays after the end of {@code ui}. */
        KEPT_DIR,
        /** The name of a file that stays after the end of {@code ui}. */
        KEPT_FILE,
        /** One of the configurations that the person named at the start of {@code ui}. */
        CONFIG
    }

    /** What an operation does. */
    enum Mode {
        /** It only reads: it runs with the read-only lock. */
        READ,
        /** It changes a device: a plan, then the send of that plan. */
        CHANGE,
        /** It changes a device in several steps, or needs a password: it asks while it runs. */
        DIALOG,
        /** It opens a socket and runs until its stop. */
        SERVICE,
        /** It changes files of this computer, no device. */
        LOCAL
    }

    /**
     * An argument.
     *
     * @param name the name in the request of the page
     * @param kind its type
     * @param required whether the page must give it
     * @param option the option of the command, or {@code null} for an argument in position
     * @param min the smallest number, or the fewest items
     * @param max the largest number, the most characters, or the most items
     * @param choices the values of a choice
     */
    record Arg(String name, Kind kind, boolean required, String option, long min, long max, List<String> choices) {
        Arg {
            choices = List.copyOf(choices);
        }
    }

    /**
     * An operation.
     *
     * @param name its name
     * @param command the words of the command
     * @param mode what it does
     * @param args its arguments
     * @param format the output that the page reads; empty when the command has one output only
     * @param formats the other outputs, for a download
     * @param lines whether the output is events, one on each line
     * @param typed whether the person types the name of the device before it goes on
     * @param here whether it runs in the directory where {@code ui} started, not in a directory of the job
     * @param fixed more words that the page always gives: options, or the last argument in position
     */
    record Operation(String name, List<String> command, Mode mode, List<Arg> args, String format, List<String> formats,
            boolean lines, boolean typed, boolean here, List<String> fixed) {
        Operation {
            command = List.copyOf(command);
            args = List.copyOf(args);
            formats = List.copyOf(formats);
            fixed = List.copyOf(fixed);
        }

        /** Whether it changes a device. */
        boolean changes() {
            return mode == Mode.CHANGE || mode == Mode.DIALOG;
        }
    }

    /** Gives the path of what the page names. A path is absolute, and below a directory of {@code ui}. */
    interface Paths {
        /** A file of the page, in the directory of the job. */
        String file(String reference);

        /** Files of the page, together in one directory of the job. */
        String set(List<String> references);

        /** The main file of an EDE set of the page. */
        String ede(List<String> references);

        /** A kept directory, made when needed. */
        String keptDirectory(String area, String name);

        /** A kept file. */
        String keptFile(String area, String name);

        /** A configuration of the command line of {@code ui}. */
        String configuration(String number);
    }

    /**
     * A checked argument.
     *
     * @param arg the argument
     * @param values its values; none for a flag
     */
    record Given(Arg arg, List<String> values) {
        Given {
            values = List.copyOf(values);
        }
    }

    /**
     * A checked call of an operation.
     *
     * @param operation the operation
     * @param given the arguments
     * @param format the output format, or empty
     */
    record Call(Operation operation, List<Given> given, String format) {
        Call {
            given = List.copyOf(given);
        }

        /** The words of the command line, after the global options. */
        List<String> words(Paths paths) {
            List<String> words = new ArrayList<>(operation.command());
            if (!format.isEmpty()) {
                words.add("--output=" + format);
            }
            if (operation.mode() == Mode.READ) {
                words.add("--read-only");
            }
            List<String> positionals = new ArrayList<>();
            fill(paths, words, positionals);
            if (!positionals.isEmpty()) {
                words.add("--");
                words.addAll(positionals);
            }
            return words;
        }

        /** The same command as a person types it: a file has its name only. */
        String shown(Paths names) {
            List<String> words = new ArrayList<>(operation.command());
            List<String> positionals = new ArrayList<>();
            fill(names, words, positionals);
            if (positionals.stream().anyMatch(p -> p.startsWith("-"))) {
                words.add("--");
            }
            words.addAll(positionals);
            return shell(words);
        }

        private void fill(Paths paths, List<String> options, List<String> positionals) {
            operation.fixed().stream().filter(f -> f.startsWith("--")).forEach(options::add);
            given(paths, options, positionals);
            operation.fixed().stream().filter(f -> !f.startsWith("--")).forEach(positionals::add);
        }

        private void given(Paths paths, List<String> options, List<String> positionals) {
            for (Given g : given) {
                if (g.arg().kind() == Kind.FLAG) {
                    options.add(g.arg().option());
                    continue;
                }
                String area = operation.command().get(0);
                List<String> values = switch (g.arg().kind()) {
                    case FILE, FILES -> g.values().stream().map(paths::file).toList();
                    case SET -> List.of(paths.set(g.values()));
                    case EDE -> List.of(paths.ede(g.values()));
                    case KEPT_DIR -> List.of(paths.keptDirectory(area, g.values().get(0)));
                    case KEPT_FILE -> List.of(paths.keptFile(area, g.values().get(0)));
                    case CONFIG -> List.of(paths.configuration(g.values().get(0)));
                    default -> g.values();
                };
                for (String v : values) {
                    if (g.arg().option() == null) {
                        positionals.add(v);
                    } else {
                        options.add(g.arg().option() + (g.arg().option().endsWith(":") ? "" : "=") + v);
                    }
                }
            }
        }

        /** The global options that this call gives itself, so that the ones of the session do not apply. */
        Set<String> globals() {
            Set<String> s = new LinkedHashSet<>();
            given.stream().map(g -> g.arg().option()).filter(o -> o != null && GLOBALS.contains(o)).forEach(s::add);
            if (operation.mode() == Mode.SERVICE || operation.name().equals("site-add")) {
                s.addAll(GLOBALS); // its network is not the one of the page
            }
            return s;
        }
    }

    /** The global options that an operation can give itself. */
    static final Set<String> GLOBALS = Set.of("--site", "--bind", "--port", "--broadcast", "--bbmd", "--ttl",
            "--sc-profile", "--timeout", "--retries");

    /** Makes one operation. */
    private static final class Op {
        private final String command;
        private final Mode mode;
        private final List<Arg> args = new ArrayList<>();
        private String name;
        private String format = "json";
        private List<String> formats = List.of();
        private boolean lines;
        private boolean typed;
        private boolean here;
        private List<String> fixed = List.of();

        Op(Mode mode, String command) {
            this.mode = mode;
            this.command = command;
            this.name = command.replace(' ', '-');
        }

        private Op add(String n, Kind k, boolean required, String option, long min, long max, String... choices) {
            args.add(new Arg(n, k, required, option, min, max, Arrays.asList(choices)));
            return this;
        }

        private static String camel(String option) {
            StringBuilder sb = new StringBuilder();
            for (String p : option.substring(2).split("-")) {
                sb.append(sb.isEmpty() ? p : p.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + p.substring(1));
            }
            return sb.toString();
        }

        Op name(String n) {
            name = n;
            return this;
        }

        Op pos(String... names) {
            for (String n : names) {
                add(n, Kind.TEXT, true, null, 1, MAX_TEXT);
            }
            return this;
        }

        Op maybe(String n) {
            return add(n, Kind.TEXT, false, null, 1, MAX_TEXT);
        }

        Op list(String n, boolean required) {
            return add(n, Kind.TEXTS, required, null, 1, MAX_ITEMS);
        }

        Op one(String n, String... choices) {
            return add(n, Kind.CHOICE, true, null, 0, 0, choices);
        }

        Op text(String... options) {
            for (String o : options) {
                add(camel(o), Kind.TEXT, false, o, 1, MAX_TEXT);
            }
            return this;
        }

        Op need(String... options) {
            for (String o : options) {
                add(camel(o), Kind.TEXT, true, o, 1, MAX_TEXT);
            }
            return this;
        }

        Op texts(String... options) {
            for (String o : options) {
                add(camel(o), Kind.TEXTS, false, o, 1, MAX_ITEMS);
            }
            return this;
        }

        Op needTexts(String option) {
            return add(camel(option), Kind.TEXTS, true, option, 1, MAX_ITEMS);
        }

        Op num(String option, long min, long max) {
            return add(camel(option), Kind.INTEGER, false, option, min, max);
        }

        Op needNum(String option, long min, long max) {
            return add(camel(option), Kind.INTEGER, true, option, min, max);
        }

        Op flag(String... options) {
            for (String o : options) {
                add(camel(o), Kind.FLAG, false, o, 0, 0);
            }
            return this;
        }

        Op time(String... options) {
            for (String o : options) {
                add(camel(o), Kind.DURATION, false, o, 0, 0);
            }
            return this;
        }

        Op choice(String option, String... choices) {
            return add(camel(option), Kind.CHOICE, false, option, 0, 0, choices);
        }

        Op file(String n, Kind k, boolean required, String option) {
            return add(n, k, required, option, 1, k == Kind.FILES ? 8 : MAX_FILES);
        }

        /** Devices in position, or all of them. */
        Op devices() {
            return list("devices", false).flag("--all").time("--wait");
        }

        /** The remote part of the address of the device. */
        Op remote() {
            return num("--network", 1, 65_534).text("--mac");
        }

        /** The network settings of a service: its own address and port. */
        Op own() {
            return need("--bind").needNum("--port", 0, 65_535).text("--broadcast");
        }

        Op out(String f, String... others) {
            format = f;
            formats = Arrays.asList(others);
            return this;
        }

        Op lines() {
            lines = true;
            return this;
        }

        Op typed() {
            typed = true;
            return this;
        }

        Op here() {
            here = true;
            return this;
        }

        Op fixed(String... words) {
            fixed = Arrays.asList(words);
            return this;
        }

        Operation build() {
            return new Operation(name, Arrays.asList(command.split(" ")), mode, args, format, formats, lines, typed,
                    here, fixed);
        }
    }

    private static Op read(String command) {
        return new Op(Mode.READ, command);
    }

    private static Op change(String command) {
        return new Op(Mode.CHANGE, command);
    }

    private static Op dialog(String command) {
        return new Op(Mode.DIALOG, command);
    }

    private static Op local(String command) {
        return new Op(Mode.LOCAL, command);
    }

    private static Op service(String command) {
        return new Op(Mode.SERVICE, command).lines();
    }

    private static final long INSTANCE = 4_194_302;
    private static final long U32 = 4_294_967_295L;
    private static final long MANY = 10_000_000;
    /** The largest integer that a script of the page gives without a loss. */
    private static final long SAFE = (1L << 53) - 1;

    /** The table. */
    static final List<Operation> ALL = List.of(
            // The site
            read("discover").time("--wait").flag("--deep").num("--network", 1, 65_534).num("--max", 1, 100_000)
                    .maybe("range").out("json", "csv"),
            read("routers").time("--wait"),
            read("survey").flag("--deep").time("--wait").out("json", "md").fixed("--report=survey.html"),
            read("ping").pos("device").num("--count", 1, 100_000).time("--interval").remote(),
            read("doctor").time("--wait"),
            read("who-has").pos("name").time("--wait"),
            read("audit health").devices().time("--slow", "--drift"),
            // The objects of a device
            read("objects").pos("device").text("--type").flag("--values").num("--max", 1, 100_000).remote()
                    .out("json", "csv"),
            read("props").pos("device", "object").remote(),
            read("read").pos("device").maybe("object").list("properties", false).num("--index", 0, U32)
                    .file("points", Kind.FILE, false, "--points").remote().out("json", "csv"),
            read("priority").pos("device", "object").remote(),
            read("epics").pos("device").remote().out("").fixed("--file=epics.txt"),
            read("audit overrides").devices().texts("--priorities").num("--max-objects", 1, 100_000),
            change("write").pos("device", "object", "value").needNum("--priority", 1, 16).text("--property")
                    .num("--index", 0, U32).flag("--json-value").remote(),
            change("write").name("write-plain").pos("device", "object", "value").need("--property")
                    .num("--index", 0, U32).flag("--json-value").remote(),
            change("relinquish").pos("device", "object").needNum("--priority", 1, 16).remote(),
            change("create").pos("device", "type").num("--instance", 0, INSTANCE).text("--name")
                    .file("props", Kind.FILE, false, "--props").remote(),
            change("delete").pos("device", "object").remote().typed(),
            // Live values
            read("watch").pos("device").list("objects", true).text("--property").time("--poll", "--duration")
                    .num("--count", 1, 1_000_000).remote().out("jsonl").lines(),
            read("listen").time("--duration").num("--count", 1, 1_000_000).text("--device").flag("--messages")
                    .remote().out("jsonl").lines(),
            // Alarms
            read("alarms").devices(),
            read("event-log").pos("device", "object").text("--from", "--to").num("--last", 1, MANY)
                    .num("--limit", 1, MANY).remote().out("json", "csv"),
            read("enrollments").pos("device").choice("--acknowledgment", "all", "acked", "not-acked")
                    .num("--class", 0, INSTANCE).remote(),
            read("recipients show").pos("device", "object").remote(),
            change("ack").pos("device", "object").one("transition", "to-offnormal", "to-fault", "to-normal")
                    .text("--source", "--state").num("--process-id", 0, U32).remote(),
            change("life-safety").pos("device", "operation").maybe("object").text("--source")
                    .num("--process-id", 0, U32).remote(),
            change("recipients add").pos("device", "object", "recipient").num("--process-id", 0, U32)
                    .flag("--confirmed").texts("--transitions", "--days").text("--from", "--to").remote(),
            change("recipients remove").pos("device", "object", "recipient").num("--process-id", 0, U32).remote(),
            change("recipients subscribe").pos("device", "object", "recipient").time("--for")
                    .num("--process-id", 0, U32).flag("--confirmed").remote(),
            change("recipients unsubscribe").pos("device", "object", "recipient").num("--process-id", 0, U32)
                    .remote(),
            // Trends and schedules
            read("trend").pos("device", "object").num("--member", 1, 65_535).text("--from", "--to")
                    .num("--last", 1, MANY).num("--limit", 1, MANY).remote().out("json", "csv"),
            read("schedule show").pos("device", "object").remote(),
            change("schedule set").pos("device", "object").file("file", Kind.FILE, true, null).remote(),
            // Management of a device
            dialog("backup").pos("device").num("--max-size", 1, 1L << 32).remote().fixed("--dir=backup"),
            dialog("restore").pos("device").file("files", Kind.SET, true, "--dir").remote().typed(),
            read("file get").pos("device", "object").num("--max-size", 1, 1L << 32).remote().fixed("content.bin"),
            change("file put").pos("device", "object").file("file", Kind.FILE, true, null)
                    .num("--max-size", 1, 1L << 32).remote(),
            dialog("reinit").pos("device").one("state", "warmstart", "coldstart", "activate-changes", "start-backup",
                    "end-backup", "start-restore", "end-restore", "abort-restore").num("--instance", 0, INSTANCE)
                    .remote().typed(),
            dialog("dcc").pos("device").one("state", "enable", "disable-initiation", "disable")
                    .num("--duration", 1, 65_535).num("--instance", 0, INSTANCE).remote().typed(),
            read("time-sync").name("time-check").devices().fixed("--check"),
            change("time-sync").devices().flag("--utc", "--local", "--everyone"),
            // Commissioning
            change("who-am-i").needNum("--vendor", 0, 65_535).need("--model", "--serial"),
            change("you-are").needNum("--vendor", 0, 65_535).need("--model", "--serial")
                    .num("--instance", 0, INSTANCE).text("--mac"),
            change("write-group").pos("group").list("channels", true).text("--to").flag("--everyone")
                    .needNum("--priority", 1, 16).flag("--inhibit-delay").choice("--layout", "standard",
                            "priority-first-tagged-value", "priority-first-untagged-value").remote(),
            change("text-message").pos("device", "text").text("--class").flag("--urgent")
                    .num("--source-device", 0, INSTANCE + 1).flag("--unconfirmed").remote(),
            change("private-transfer").pos("device", "vendor", "service").text("--params").flag("--unconfirmed")
                    .remote(),
            dialog("checkout").file("plan", Kind.FILE, true, null).fixed("--report=checkout.html",
                    "--junit=checkout.xml"),
            read("probe").pos("device").num("--max-objects", 1, 5000).time("--wait").flag("--no-cov"),
            dialog("probe-write").pos("device").texts("--object").num("--priority", 1, 16)
                    .flag("--allow-objects", "--allow-file").text("--acknowledge").flag("--time-sync",
                            "--communication-control", "--backup", "--restore", "--restart").typed(),
            // The network
            read("bbmd show").pos("bbmd"),
            change("bbmd add").pos("bbmd").list("entries", true).typed(),
            change("bbmd remove").pos("bbmd").list("entries", true).typed(),
            change("bbmd set").pos("bbmd").list("entries", true).typed(),
            change("bbmd unregister").pos("bbmd", "foreign").typed(),
            service("bbmd run").own().texts("--peer").num("--foreign-devices", 0, 10_000).texts("--allow-foreign")
                    .num("--max-broadcasts", 1, 10_000).time("--duration").out("jsonl"),
            local("sc cert").file("set", Kind.KEPT_DIR, true, null).list("names", true).num("--days", 1, 825)
                    .text("--ca-name"),
            service("sc hub").file("certificate", Kind.FILE, true, null).file("key", Kind.FILE, true, null)
                    .need("--listen").file("ca", Kind.FILES, true, "--ca").num("--device", 0, INSTANCE)
                    .text("--name").num("--max-connections", 1, 1000).time("--duration").out("jsonl"),
            service("sim").own().file("ede", Kind.SET, false, "--ede").text("--prefix")
                    .file("from", Kind.FILE, false, "--from").num("--device", 0, INSTANCE)
                    .num("--gateway", 0, INSTANCE).num("--network", 1, 65_534).num("--virtual-network", 1, 65_534)
                    .text("--gateway-name", "--name", "--charset").flag("--strict").num("--max-devices", 1, 100_000)
                    .num("--max-objects", 1, 1_000_000).texts("--allow-write", "--notify").flag("--keep-recipients")
                    .texts("--allow-ack", "--allow-recipients").flag("--accept-events").num("--vendor-id", 0, 65_535)
                    .choice("--generator", "ramp", "walk", "sine", "square")
                    .file("replay", Kind.FILE, false, "--generator=replay:").time("--period")
                    .num("--seed", 0, SAFE).file("stateDir", Kind.KEPT_DIR, false,
                            "--state-dir").time("--duration").out(""),
            read("serve").name("serve-check").file("configuration", Kind.CONFIG, true, null).fixed("--check").here(),
            service("serve").file("configuration", Kind.CONFIG, true, null).text("--bind")
                    .num("--port", 0, 65_535).text("--broadcast").flag("--watch-config")
                    .text("--metrics").texts("--metrics-allow-from").time("--duration").out("").here(),
            // Files to compare
            read("snapshot").devices().num("--max-objects", 1, 100_000).fixed("--file=snapshot.json"),
            read("diff").file("before", Kind.FILE, true, null).file("after", Kind.FILE, false, null).flag("--live")
                    .texts("--ignore"),
            read("ede export").devices().need("--prefix").num("--max-points", 1, 100_000).fixed("--dir=ede"),
            read("ede check").file("files", Kind.SET, true, null).pos("prefix").text("--charset").flag("--strict"),
            read("ede diff").file("before", Kind.EDE, true, null).file("after", Kind.EDE, true, null)
                    .text("--charset"),
            // What changed
            read("audit log").text("--session").num("--last", 1, 100_000).flag("--all-files"),
            change("undo").text("--session"),
            read("audit-query").pos("device", "log").num("--target", 0, INSTANCE).num("--source", 0, INSTANCE)
                    .text("--object", "--property").num("--priority", 1, 16).text("--operation")
                    .choice("--result", "all", "succeeded", "failed").num("--from-sequence", 0, SAFE)
                    .num("--limit", 1, 100_000).remote(),
            change("audit-notify").pos("device").need("--operation").needNum("--source", 0, INSTANCE)
                    .needNum("--target", 0, INSTANCE).text("--object", "--property").num("--priority", 1, 16)
                    .text("--value", "--error", "--comment").num("--user", 0, 65_535).num("--role", 0, 255)
                    .flag("--unconfirmed").remote(),
            read("auth-token").pos("device").needNum("--client", 0, INSTANCE + 1).needTexts("--audience")
                    .texts("--scope-bit", "--extended-scope").file("verifyWith", Kind.FILE, false, "--verify-with").text("--verify-from")
                    .file("out", Kind.KEPT_FILE, false, "--out").remote(),
            // Settings
            local("site add").pos("name").text("--bind").num("--port", 0, 65_535).text("--broadcast", "--bbmd")
                    .num("--ttl", 30, 65_535).time("--timeout").num("--retries", 0, 10).flag("--read-only")
                    .num("--default-priority", 1, 16).flag("--force"),
            read("site list"),
            read("site show").maybe("name"),
            local("site use").pos("name"),
            local("site remove").pos("name"),
            read("skills list").here(),
            read("skills show").pos("skill").maybe("file").out("").here(),
            dialog("skills install").list("skills", false).choice("--agent", "auto", "claude", "generic")
                    .choice("--scope", "project", "user").flag("--force").here(),
            dialog("skills update").list("skills", false).choice("--agent", "auto", "claude", "generic")
                    .choice("--scope", "project", "user").flag("--force").here(),
            dialog("skills remove").list("skills", false).choice("--agent", "auto", "claude", "generic")
                    .choice("--scope", "project", "user").flag("--force").here(),
            read("completion").one("shell", "bash", "zsh", "fish", "powershell").out(""),
            read("describe").choice("--page", "commands", "limits", "names").out("md"),
            read("version")).stream().map(Op::build).toList();

    private Operations() {
    }

    /** The operation of a name, if the table has it. */
    static Optional<Operation> find(Object name) {
        return ALL.stream().filter(o -> o.name().equals(name)).findFirst();
    }

    /**
     * Checks the arguments of the page.
     *
     * @param o the operation
     * @param request the arguments: a JSON object, or {@code null}
     * @param format the output that the page asks for, or {@code null} for the one that it reads
     * @return the call
     * @throws IllegalArgumentException with a message for the person when an argument is not valid
     */
    static Call call(Operation o, Object request, Object format) {
        if (request != null && !(request instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("the arguments must be an object");
        }
        if (format != null && !o.formats().contains(format)) {
            throw new IllegalArgumentException("this operation does not have this output");
        }
        Map<?, ?> args = request == null ? Map.of() : (Map<?, ?>) request;
        for (Object k : args.keySet()) {
            if (o.args().stream().noneMatch(a -> a.name().equals(k))) {
                throw new IllegalArgumentException("unknown argument '" + Text.oneLine(cut(String.valueOf(k))) + "'");
            }
        }
        List<Given> given = new ArrayList<>();
        for (Arg a : o.args()) {
            Object v = args.get(a.name());
            if (v == null) {
                if (a.required()) {
                    throw new IllegalArgumentException("'" + a.name() + "' is required");
                }
            } else if (a.kind() == Kind.FLAG) {
                if (!(v instanceof Boolean on)) {
                    throw new IllegalArgumentException("'" + a.name() + "': give true or false");
                }
                if (on) {
                    given.add(new Given(a, List.of()));
                }
            } else {
                given.add(new Given(a, values(a, v)));
            }
        }
        return new Call(o, given, format == null ? o.format() : (String) format);
    }

    private static List<String> values(Arg a, Object v) {
        return switch (a.kind()) {
            case TEXT, FILE -> List.of(textOf(a, v, a.kind() == Kind.FILE ? 512 : a.max()));
            case TEXTS, FILES, SET, EDE -> {
                if (!(v instanceof List<?> list) || list.size() < a.min() || list.size() > a.max()) {
                    throw new IllegalArgumentException("'" + a.name() + "': give a list of " + a.min() + " to "
                            + a.max() + " items");
                }
                yield list.stream().map(x -> textOf(a, x, MAX_TEXT)).toList();
            }
            case INTEGER, CONFIG -> {
                if (!(v instanceof Long n) || n < (a.kind() == Kind.CONFIG ? 0 : a.min()) || n > a.max()) {
                    throw new IllegalArgumentException("'" + a.name() + "': give an integer from " + a.min() + " to "
                            + a.max());
                }
                yield List.of(Long.toString(n));
            }
            case DURATION -> {
                if (!(v instanceof String s) || !DURATION.matcher(s).matches() || Durations.parse(s).isEmpty()) {
                    throw new IllegalArgumentException("'" + a.name() + "': give a duration, such as 3s");
                }
                yield List.of(s);
            }
            case CHOICE -> {
                if (!(v instanceof String s) || !a.choices().contains(s)) {
                    throw new IllegalArgumentException("'" + a.name() + "': give one of " + a.choices());
                }
                yield List.of(s);
            }
            case KEPT_DIR, KEPT_FILE -> {
                if (!(v instanceof String s) || !NAME.matcher(s).matches()) {
                    throw new IllegalArgumentException("'" + a.name() + "': give a name of 1 to 64 letters, digits, "
                            + "'.', '-' and '_'");
                }
                yield List.of(s);
            }
            case FLAG -> throw new IllegalStateException("a flag has no value");
        };
    }

    private static String textOf(Arg a, Object v, long max) {
        if (!(v instanceof String s) || s.isEmpty() || s.length() > max
                || !s.chars().allMatch(c -> c >= 0x20 && c != 0x7f)) {
            throw new IllegalArgumentException("'" + a.name() + "': give a text of 1 to " + max
                    + " characters, without control characters");
        }
        return s;
    }

    private static String cut(String s) {
        return s.length() > 64 ? s.substring(0, 64) + "…" : s;
    }

    /** Words as a POSIX shell reads them. */
    static String shell(List<String> words) {
        return String.join(" ", words.stream().map(w -> {
            String quoted = "'" + w.replace("'", "'\\''") + "'";
            return PLAIN.matcher(w).matches() ? w : quoted;
        }).toList());
    }
}
