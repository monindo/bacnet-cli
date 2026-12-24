package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlMap;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlValue;
import com.monindo.protocol.bacnet.cli.output.Names;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Bounds;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Device;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Gateway;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Log;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.OnWrite;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Parse;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Point;
import com.monindo.protocol.bacnet.cli.serve.ServeConfig.Source;
import com.monindo.protocol.bacnet.cli.sim.Generator;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Reads a {@code serve} configuration file and checks every rule: the keys, the ranges, the two locks of a write, the
 * object types that take a source, a write or a log. A failure is a usage error with the file, the line and the
 * column. The objects themselves are checked by {@link ServedObjects}, which the reader calls, so that a file that
 * passes here makes servers that start.
 */
public final class ServeConfigReader {

    private static final int MAX_POINTER_CHARS = 1024;
    private static final int MAX_URI_CHARS = 2048;

    private final Path file;
    private final Path base;

    private ServeConfigReader(Path file) {
        this.file = file.toAbsolutePath().normalize();
        Path parent = this.file.getParent();
        this.base = parent == null ? this.file : parent;
    }

    /**
     * Reads and checks a configuration file.
     *
     * @param file the file
     * @return the configuration
     * @throws CliException with {@link ExitCode#USAGE} if the file cannot be read or breaks a rule
     */
    public static ServeConfig read(Path file) {
        String text;
        try {
            text = SecureFiles.read(file, Limits.MAX_CONFIG_BYTES);
        } catch (NoSuchFileException e) {
            throw new CliException(ExitCode.USAGE, "no file " + file);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, file + " cannot be read: " + SecureFiles.reason(e));
        }
        return parse(text, file);
    }

    /**
     * Checks the text of a configuration file.
     *
     * @param text the YAML text
     * @param file the file, for the messages and the relative paths
     * @return the configuration
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that breaks a rule
     */
    public static ServeConfig parse(String text, Path file) {
        return new ServeConfigReader(file).config(Yaml.readMap(text, file.toString()));
    }

    private ServeConfig config(YamlMap root) {
        Optional<Gateway> gateway = root.map("gateway").map(this::gateway);
        List<Device> devices = new ArrayList<>();
        if (gateway.isEmpty()) {
            if (root.has("devices")) {
                throw root.error("'devices' needs a 'gateway' section; one device takes 'device' and 'objects'");
            }
            YamlMap d = root.map("device").orElseThrow(() -> root.error("the key 'device' is missing"));
            devices.add(device(d, root.list("objects"), root));
        } else {
            if (root.has("device") || root.has("objects")) {
                throw root.error("with a 'gateway', give each device and its objects under 'devices'");
            }
            List<YamlValue> items = root.list("devices");
            if (items.isEmpty()) {
                throw root.error("'devices' is empty: give one device or more behind the gateway");
            }
            if (items.size() > Limits.SERVE_DEVICES) {
                throw root.error("at most " + Limits.SERVE_DEVICES + " devices behind one gateway");
            }
            Set<Integer> instances = new HashSet<>();
            instances.add(gateway.get().instance());
            for (YamlValue v : items) {
                YamlMap entry = v.map();
                YamlMap d = entry.map("device").orElseThrow(() -> entry.error("the key 'device' is missing"));
                Device device = device(d, entry.list("objects"), entry);
                entry.noOtherKeys();
                if (!instances.add(device.instance())) {
                    throw d.error("device " + device.instance() + " is given twice, or is the gateway");
                }
                devices.add(device);
            }
        }
        Optional<SiteProfile.Network> network = root.map("network").map(SiteProfile::network);
        Optional<SiteProfile.ForeignDeviceSettings> fd = root.map("foreign-device").map(SiteProfile::foreignDevice);
        Optional<SiteProfile.ScSettings> sc = root.map("secure-connect").map(SiteProfile::secureConnect);
        List<InetAddress> allowFrom = new ArrayList<>();
        Optional<YamlMap> writes = root.map("writes");
        boolean allowSecureConnect = writes.flatMap(w -> w.bool("allow-secure-connect")).orElse(false);
        writes.ifPresent(w -> {
            List<YamlValue> from = w.list("allow-from");
            if (from.size() > Limits.MAX_ALLOW_WRITE) {
                throw w.error("writes.allow-from: at most " + Limits.MAX_ALLOW_WRITE + " addresses");
            }
            for (YamlValue v : from) {
                InetAddress a = literal(v);
                if (!allowFrom.contains(a)) {
                    allowFrom.add(a);
                }
            }
            w.noOtherKeys();
        });
        Optional<Path> stateDir = root.value("state-dir").map(v -> {
            Path dir = base.resolve(v.text()).normalize();
            if (!Files.isDirectory(dir)) {
                throw v.error("state-dir: " + dir + " is not a directory");
            }
            return dir;
        });
        Bounds bounds = root.map("limits").map(this::bounds).orElse(Bounds.DEFAULT);
        root.noOtherKeys();
        ServeConfig config = new ServeConfig(file, gateway, devices, network, fd, sc, allowFrom,
                allowSecureConnect, stateDir, bounds);
        for (Device d : devices) {
            ServedObjects.build(d);
        }
        return config;
    }

    private static InetAddress literal(YamlValue v) {
        try {
            return Addresses.literal(v.text(), "writes.allow-from");
        } catch (CliException e) {
            throw v.error("writes.allow-from: '" + Text.escape(v.text()) + "' is not an IP address");
        }
    }

    private Gateway gateway(YamlMap m) {
        int instance = required(m, "instance", 0, 4_194_302);
        String name = m.text("name").orElse("Gateway");
        int vendor = m.integer("vendor-id", 0, 65_535).orElse(999);
        int network = required(m, "network", 1, 65_534);
        int virtual = required(m, "virtual-network", 1, 65_534);
        if (network == virtual) {
            throw m.error("gateway: 'network' and 'virtual-network' must differ");
        }
        m.noOtherKeys();
        return new Gateway(instance, name, vendor, network, virtual);
    }

    private static int required(YamlMap m, String key, int min, int max) {
        OptionalInt v = m.integer(key, min, max);
        if (v.isEmpty()) {
            throw m.error("the key '" + key + "' is missing");
        }
        return v.getAsInt();
    }

    private Device device(YamlMap d, List<YamlValue> items, YamlMap holder) {
        int instance = required(d, "instance", 0, 4_194_302);
        String name = d.text("name").orElseThrow(() -> d.error("device: the key 'name' is missing"));
        int vendor = d.integer("vendor-id", 0, 65_535).orElse(999);
        Optional<String> description = d.text("description");
        Optional<String> location = d.text("location");
        d.noOtherKeys();
        if (items.isEmpty()) {
            throw holder.error("device " + instance + ": 'objects' is empty");
        }
        if (items.size() > Limits.SERVE_OBJECTS) {
            throw holder.error("device " + instance + ": at most " + Limits.SERVE_OBJECTS + " objects");
        }
        List<Point> points = new ArrayList<>();
        Set<ObjectIdentifier> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (YamlValue v : items) {
            YamlMap m = v.map();
            Point p = point(m, v.where());
            if (!ids.add(p.id())) {
                throw m.error(p.id() + " is given twice");
            }
            if (!names.add(p.name())) {
                throw m.error("the name '" + Text.escape(p.name()) + "' is given twice");
            }
            points.add(p);
        }
        Device device = new Device(instance, name, vendor, description, location, points);
        for (Point p : points) {
            if (p.log().isPresent()) {
                ObjectIdentifier logged = p.log().get().object();
                Optional<Point> target = device.object(logged);
                if (target.isEmpty() || target.get().trendLog()) {
                    throw new CliException(ExitCode.USAGE, p.where() + ": log.object: " + logged + " is not an "
                            + "input, output or value of device " + instance);
                }
            }
        }
        return device;
    }

    private Point point(YamlMap m, String where) {
        String idText = m.text("id").orElseThrow(() -> m.error("the key 'id' is missing"));
        ObjectIdentifier id = identifier(m, "id", idText);
        String name = m.text("name").orElseThrow(() -> m.error(id + ": the key 'name' is missing"));
        Optional<String> description = m.text("description");
        boolean analog = isOneOf(id, ObjectType.ANALOG_INPUT, ObjectType.ANALOG_OUTPUT, ObjectType.ANALOG_VALUE);
        boolean binary = isOneOf(id, ObjectType.BINARY_INPUT, ObjectType.BINARY_OUTPUT, ObjectType.BINARY_VALUE);
        boolean multi = isOneOf(id, ObjectType.MULTI_STATE_INPUT, ObjectType.MULTI_STATE_OUTPUT,
                ObjectType.MULTI_STATE_VALUE);
        boolean log = id.type().equals(ObjectType.TREND_LOG);
        if (!analog && !binary && !multi && !log) {
            throw m.error(id + ": serve publishes analog, binary and multi-state inputs, outputs and values, and "
                    + "Trend Logs");
        }
        boolean input = isOneOf(id, ObjectType.ANALOG_INPUT, ObjectType.BINARY_INPUT, ObjectType.MULTI_STATE_INPUT);
        boolean output = isOneOf(id, ObjectType.ANALOG_OUTPUT, ObjectType.BINARY_OUTPUT,
                ObjectType.MULTI_STATE_OUTPUT);
        OptionalInt units = analog ? units(m) : forbidden(m, id, "units", OptionalInt.empty());
        Optional<Float> cov = analog ? m.value("cov-increment").map(v -> real(v, "cov-increment", 0, Float.MAX_VALUE))
                : forbidden(m, id, "cov-increment", Optional.empty());
        Optional<Float> min = analog ? m.value("min").map(v -> real(v, "min", -Float.MAX_VALUE, Float.MAX_VALUE))
                : forbidden(m, id, "min", Optional.empty());
        Optional<Float> max = analog ? m.value("max").map(v -> real(v, "max", -Float.MAX_VALUE, Float.MAX_VALUE))
                : forbidden(m, id, "max", Optional.empty());
        if (min.isPresent() != max.isPresent() || min.isPresent() && min.get() > max.get()) {
            throw m.error(id + ": give 'min' and 'max' together, with min at most max");
        }
        List<String> states = new ArrayList<>();
        if (multi) {
            for (YamlValue v : m.list("states")) {
                states.add(v.text());
            }
            if (states.isEmpty()) {
                throw m.error(id + ": a multi-state object needs 'states', the text of each state");
            }
            if (new HashSet<>(states).size() != states.size()) {
                throw m.error(id + ": states: give each text once");
            }
        } else {
            forbidden(m, id, "states", null);
        }
        Optional<String> active = binary ? m.text("active-text") : forbidden(m, id, "active-text", Optional.empty());
        Optional<String> inactive = binary ? m.text("inactive-text")
                : forbidden(m, id, "inactive-text", Optional.empty());
        if (active.isPresent() != inactive.isPresent()) {
            throw m.error(id + ": give 'active-text' and 'inactive-text' together");
        }
        Shape shape = new Shape(id, analog, binary, multi, states, active, inactive);
        Optional<BACnetValue> value = log ? forbidden(m, id, "value", Optional.empty())
                : m.value("value").map(v -> shape.value(v, v.text()));
        boolean writable = m.bool("writable").orElse(false);
        if (writable && (input || log)) {
            throw m.error(id + ": only an output or a value can be writable");
        }
        Set<Integer> priorities = new LinkedHashSet<>();
        for (YamlValue v : m.list("priorities")) {
            priorities.add(integer(v, "priorities", 1, 16));
        }
        if (!priorities.isEmpty() && !writable) {
            throw m.error(id + ": 'priorities' needs 'writable: true'");
        }
        Optional<Source> source = m.map("source").map(s -> source(s, shape));
        if (source.isPresent() && (output || writable || log)) {
            throw m.error(id + ": a source gives the value of an input or of a value that is not writable");
        }
        if (value.isPresent() && source.filter(ServeConfig.Static.class::isInstance).isPresent()) {
            throw m.error(id + ": give 'value' or a static source, not both");
        }
        Optional<BACnetValue> first = value.or(() -> source.filter(ServeConfig.Static.class::isInstance)
                .map(x -> ((ServeConfig.Static) x).value()));
        if (min.isPresent() && first.isPresent() && first.get() instanceof BACnetValue.Real r
                && (r.value() < min.get() || r.value() > max.orElseThrow())) {
            throw m.error(id + ": the value " + r.value() + " is not from min to max");
        }
        Optional<OnWrite> onWrite = m.map("on-write").map(this::onWrite);
        if (onWrite.isPresent() && !writable) {
            throw m.error(id + ": 'on-write' needs 'writable: true'");
        }
        Optional<Log> logSpec = m.map("log").map(this::log);
        if (log != logSpec.isPresent()) {
            throw m.error(log ? id + ": a Trend Log needs 'log'" : id + ": only a Trend Log takes 'log'");
        }
        m.noOtherKeys();
        return new Point(id, name, description, units, cov, min, max, states, active, inactive, value, writable,
                priorities, source, onWrite, logSpec, where);
    }

    /**
     * An object identifier of the file. In a map written as {@code {…}}, YAML splits {@code analog-input,1} at the
     * comma: the message then says to put it in quotes.
     */
    private static ObjectIdentifier identifier(YamlMap m, String key, String text) {
        try {
            return ObjectNames.identifier(text);
        } catch (CliException e) {
            boolean split = m.keys().stream().anyMatch(k -> !k.isEmpty() && k.chars().allMatch(c -> c >= '0' && c <= '9'));
            throw m.error(key + ": " + e.getMessage() + (split ? "; in a map written as {...}, put the identifier "
                    + "in quotes, such as \"analog-input,1\", or write ai:1" : ""));
        }
    }

    private static boolean isOneOf(ObjectIdentifier id, ObjectType... types) {
        for (ObjectType t : types) {
            if (id.type().equals(t)) {
                return true;
            }
        }
        return false;
    }

    private static <T> T forbidden(YamlMap m, ObjectIdentifier id, String key, T empty) {
        if (m.has(key)) {
            throw m.error(id + ": '" + key + "' does not apply to this object type");
        }
        return empty;
    }

    private static OptionalInt units(YamlMap m) {
        Optional<YamlValue> v = m.value("units");
        if (v.isEmpty()) {
            return OptionalInt.empty();
        }
        String t = v.get().text();
        if (t.chars().allMatch(c -> c >= '0' && c <= '9') && !t.isEmpty() && t.length() <= 5) {
            int n = Integer.parseInt(t);
            if (n <= 65_535) {
                return OptionalInt.of(n);
            }
        }
        return Names.value(Names.Kind.UNITS, Ascii.lower(t)).map(n -> OptionalInt.of(n.intValue()))
                .orElseThrow(() -> v.get().error("units: '" + Text.escape(t) + "' is not a unit: give its name, "
                        + "such as degrees-celsius, or its number"));
    }

    private static float real(YamlValue v, String key, float min, float max) {
        String t = v.text().strip();
        if (ValueParser.decimal(t)) {
            double d = Double.parseDouble(t);
            if (d >= min && d <= max) {
                return (float) d;
            }
        }
        throw v.error(key + ": expected a number from " + min + " to " + max);
    }

    private static double decimal(YamlValue v, String key) {
        String t = v.text().strip();
        if (ValueParser.decimal(t)) {
            double d = Double.parseDouble(t);
            if (Double.isFinite(d)) {
                return d;
            }
        }
        throw v.error(key + ": expected a number");
    }

    private static int integer(YamlValue v, String key, int min, int max) {
        String t = v.text().strip();
        if (!t.isEmpty() && t.length() <= 10 && t.chars().allMatch(c -> c >= '0' && c <= '9')) {
            long n = Long.parseLong(t);
            if (n >= min && n <= max) {
                return (int) n;
            }
        }
        throw v.error(key + ": expected an integer from " + min + " to " + max);
    }

    private static Duration duration(YamlMap m, String key, Duration byDefault, Duration min, Duration max) {
        Optional<YamlValue> v = m.value(key);
        if (v.isEmpty()) {
            return byDefault;
        }
        return Durations.parse(v.get().text()).filter(d -> Durations.within(d, min, max))
                .orElseThrow(() -> v.get().error(key + ": expected a duration from " + Durations.format(min)
                        + " to " + Durations.format(max)));
    }

    private Source source(YamlMap s, Shape shape) {
        List<String> kinds = new ArrayList<>();
        for (String k : List.of("static", "exec", "file", "http", "stdin", "generator")) {
            if (s.has(k)) {
                kinds.add(k);
            }
        }
        if (kinds.size() != 1) {
            throw s.error("source: give exactly one of static, exec, file, http, stdin or generator");
        }
        Source source = switch (kinds.get(0)) {
            case "static" -> {
                YamlValue v = s.value("static").orElseThrow();
                yield new ServeConfig.Static(shape.value(v, v.text()));
            }
            case "exec" -> new ServeConfig.Exec(argv(s, "exec"), every(s),
                    duration(s, "timeout", Limits.SERVE_EXEC_TIMEOUT, Limits.MIN_SERVE_TIMEOUT,
                            Limits.MAX_SERVE_TIMEOUT), parse(s, shape), scale(s), offset(s));
            case "file" -> new ServeConfig.FileRead(base.resolve(s.text("file").orElseThrow()).normalize(), every(s),
                    parse(s, shape), scale(s), offset(s));
            case "http" -> http(s, shape);
            case "stdin" -> {
                if (!s.bool("stdin").orElse(false)) {
                    throw s.error("source.stdin: give 'stdin: true'");
                }
                yield new ServeConfig.Stdin();
            }
            default -> generator(s, shape);
        };
        s.noOtherKeys();
        return source;
    }

    private static Duration every(YamlMap s) {
        return duration(s, "every", Limits.SERVE_PERIOD, Limits.MIN_SERVE_PERIOD, Limits.MAX_SERVE_PERIOD);
    }

    private static double scale(YamlMap s) {
        return s.value("scale").map(v -> decimal(v, "scale")).orElse(1.0);
    }

    private static double offset(YamlMap s) {
        return s.value("offset").map(v -> decimal(v, "offset")).orElse(0.0);
    }

    private static Parse parse(YamlMap s, Shape shape) {
        Optional<YamlValue> v = s.value("parse");
        if (v.isEmpty()) {
            return shape.analog() ? Parse.NUMBER : shape.binary() ? Parse.BOOLEAN : Parse.STATE;
        }
        return switch (v.get().text()) {
            case "number" -> Parse.NUMBER;
            case "boolean" -> Parse.BOOLEAN;
            case "state" -> Parse.STATE;
            case "json" -> Parse.JSON;
            default -> throw v.get().error("parse: expected number, boolean, state or json");
        };
    }

    private Source http(YamlMap s, Shape shape) {
        YamlValue v = s.value("http").orElseThrow();
        String t = v.text();
        URI uri;
        try {
            uri = new URI(t);
        } catch (URISyntaxException e) {
            throw v.error("http: not a valid address");
        }
        String scheme = uri.getScheme() == null ? "" : Ascii.lower(uri.getScheme());
        if (t.length() > MAX_URI_CHARS || !(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw v.error("http: give an http:// or https:// address with a host, at most " + MAX_URI_CHARS
                    + " characters, with no user name and no fragment");
        }
        Optional<String> pointer = s.value("json-pointer").map(p -> {
            String ptr = p.text();
            if (ptr.length() > MAX_POINTER_CHARS || !JsonPointer.valid(ptr)) {
                throw p.error("json-pointer: expected a JSON pointer such as /current/temperature");
            }
            return ptr;
        });
        Parse parse = pointer.isPresent() && !s.has("parse") ? Parse.JSON : parse(s, shape);
        return new ServeConfig.Http(uri, pointer, every(s), duration(s, "timeout", Limits.SERVE_HTTP_TIMEOUT,
                Limits.MIN_SERVE_TIMEOUT, Limits.MAX_SERVE_TIMEOUT), parse, scale(s), offset(s));
    }

    private static Source generator(YamlMap s, Shape shape) {
        YamlValue v = s.value("generator").orElseThrow();
        if (!shape.id().type().equals(ObjectType.ANALOG_INPUT)) {
            throw v.error("generator: only an analog input takes a generator");
        }
        Generator g = switch (v.text()) {
            case "ramp" -> Generator.RAMP;
            case "walk" -> Generator.WALK;
            case "sine" -> Generator.SINE;
            case "square" -> Generator.SQUARE;
            default -> throw v.error("generator: expected ramp, walk, sine or square");
        };
        long seed = s.value("seed").map(x -> (long) integer(x, "seed", 0, Integer.MAX_VALUE)).orElse(1L);
        return new ServeConfig.Gen(g, duration(s, "every", Limits.SIM_PERIOD, Limits.MIN_SERVE_PERIOD,
                Limits.MAX_SERVE_PERIOD), seed);
    }

    private List<String> argv(YamlMap m, String key) {
        List<YamlValue> items = m.list(key);
        if (items.isEmpty() || items.size() > Limits.MAX_SERVE_ARGS) {
            throw m.error(key + ": give the program and its arguments as a list, at most " + Limits.MAX_SERVE_ARGS
                    + " items; a shell is never used");
        }
        List<String> argv = new ArrayList<>();
        for (YamlValue v : items) {
            String a = v.text();
            if (a.length() > Limits.MAX_SERVE_ARG_CHARS || a.indexOf('\0') >= 0) {
                throw v.error(key + ": an argument has at most " + Limits.MAX_SERVE_ARG_CHARS
                        + " characters and no NUL character");
            }
            argv.add(a);
        }
        String program = argv.get(0);
        if (program.isBlank()) {
            throw items.get(0).error(key + ": the program is empty");
        }
        if (program.indexOf('/') >= 0 || program.indexOf('\\') >= 0) {
            argv.set(0, base.resolve(program).normalize().toString());
        }
        return argv;
    }

    private OnWrite onWrite(YamlMap m) {
        List<String> argv = argv(m, "exec");
        Duration timeout = duration(m, "timeout", Limits.SERVE_ON_WRITE_TIMEOUT, Limits.MIN_SERVE_TIMEOUT,
                Limits.MAX_SERVE_ON_WRITE_TIMEOUT);
        boolean keep = m.value("on-failure").map(v -> switch (v.text()) {
            case "revert" -> false;
            case "keep" -> true;
            default -> throw v.error("on-failure: expected revert or keep");
        }).orElse(false);
        m.noOtherKeys();
        return new OnWrite(argv, timeout, keep);
    }

    private Log log(YamlMap m) {
        YamlValue o = m.value("object").orElseThrow(() -> m.error("log: the key 'object' is missing"));
        ObjectIdentifier object = identifier(m, "log.object", o.text());
        Duration every = duration(m, "every", Duration.ofMinutes(1), Limits.MIN_SERVE_PERIOD, Duration.ofDays(1));
        if (every.toMillis() % 10 != 0) {
            throw m.error("log.every: a multiple of 10 ms");
        }
        int buffer = m.value("buffer").map(v -> integer(v, "buffer", 1, Limits.MAX_SERVE_LOG_BUFFER))
                .orElse(Limits.SERVE_LOG_BUFFER);
        m.noOtherKeys();
        return new Log(object, every, buffer);
    }

    private Bounds bounds(YamlMap m) {
        int scripts = m.integer("scripts", 1, Limits.MAX_SERVE_SCRIPTS).orElse(Limits.SERVE_SCRIPTS);
        int output = m.integer("output-bytes", Limits.MIN_SERVE_OUTPUT, Limits.MAX_SERVE_OUTPUT)
                .orElse(Limits.SERVE_OUTPUT);
        int lines = m.integer("stdin-lines-per-second", 1, Limits.MAX_SERVE_STDIN_LINES)
                .orElse(Limits.SERVE_STDIN_LINES);
        int http = m.integer("http-bytes", Limits.MIN_SERVE_HTTP, Limits.MAX_SERVE_HTTP).orElse(Limits.SERVE_HTTP);
        m.noOtherKeys();
        return new Bounds(scripts, output, lines, http);
    }
}
