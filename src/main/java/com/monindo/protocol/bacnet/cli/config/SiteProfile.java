package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlMap;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlValue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A site profile: the network settings, aliases and safety settings of one site, from
 * {@code <config dir>/sites/<name>.yaml}. Immutable. A profile holds references to secrets (a file, an environment
 * variable, a prompt), never a secret.
 *
 * @param name the name of the profile: the file name without {@code .yaml}
 * @param network the BACnet/IP or BACnet/IPv6 settings
 * @param foreignDevice the foreign-device registration
 * @param secureConnect the BACnet/SC settings
 * @param deviceAliases device aliases: a name, then an instance or an address
 * @param pointAliases point aliases: a name, then a device and an object
 * @param readOnly whether every change is refused; only an edit of the file removes it
 * @param defaultPriority the write priority when {@code --priority} is not given, 1 to 16
 * @param timeout the APDU timeout
 * @param retries the retries of a confirmed request
 * @param passwords where the passwords of DeviceCommunicationControl and ReinitializeDevice come from: {@code default},
 *        or a device alias or instance, then the reference to the secret
 * @param agentWrites the objects and priorities that an agent may write through {@code mcp --allow-write}, in the
 *        order of the file; empty when the profile lets an agent write nothing
 */
public record SiteProfile(String name, Optional<Network> network, Optional<ForeignDeviceSettings> foreignDevice,
        Optional<ScSettings> secureConnect, Map<String, String> deviceAliases, Map<String, Point> pointAliases,
        boolean readOnly, OptionalInt defaultPriority, Optional<Duration> timeout, OptionalInt retries,
        Map<String, SecretReference> passwords, List<WriteGrant> agentWrites) {

    /** The most entries of {@code mcp.writable}. */
    public static final int MAX_AGENT_WRITES = 1000;

    /** The form of a profile name: letters, digits, dots, hyphens and underscores; 1 to 64 characters. */
    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /**
     * Copies the maps.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public SiteProfile {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(foreignDevice, "foreignDevice");
        Objects.requireNonNull(secureConnect, "secureConnect");
        deviceAliases = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(deviceAliases));
        pointAliases = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(pointAliases));
        Objects.requireNonNull(defaultPriority, "defaultPriority");
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(retries, "retries");
        passwords = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(passwords));
        agentWrites = List.copyOf(agentWrites);
    }

    /**
     * The network section.
     *
     * @param bind the local address: IPv4, IPv6, or {@code 0.0.0.0} for every interface
     * @param port the UDP port
     * @param broadcast the broadcast address, with an optional port
     * @param multicast the IPv6 multicast group
     */
    public record Network(Optional<String> bind, OptionalInt port, Optional<String> broadcast,
            Optional<String> multicast) {
    }

    /**
     * The foreign-device registration.
     *
     * @param bbmd the BBMD, {@code host[:port]}
     * @param ttl the time to live of the registration, in seconds
     */
    public record ForeignDeviceSettings(String bbmd, int ttl) {
    }

    /**
     * The BACnet/SC settings: the node connects to a hub.
     *
     * @param hubs the primary hub URI, then an optional failover hub URI
     * @param certificate the certificate file of the node
     * @param key the private key file of the node
     * @param ca the CA certificate files
     * @param deviceUuid the device UUID of the node, kept in the profile so that it never changes
     */
    public record ScSettings(List<String> hubs, String certificate, String key, List<String> ca,
            Optional<UUID> deviceUuid) {

        /** Copies the lists. */
        public ScSettings {
            hubs = List.copyOf(hubs);
            ca = List.copyOf(ca);
        }
    }

    /**
     * A point alias.
     *
     * @param device the device: an instance, an address or a device alias
     * @param object the object, such as {@code ai:1}
     */
    public record Point(String device, String object) {
    }

    /**
     * An entry of {@code mcp.writable}: one object of one device that an agent may write, at the listed priorities.
     * The texts are as the file gives them; {@code mcp} resolves them when it starts.
     *
     * @param device the device: an instance, or a device alias of the profile whose value is an instance
     * @param object the object identifier, such as {@code av:10} or {@code analog-value,10}; not a name
     * @param priorities the write priorities, 1 to 16, without repeats; empty when the entry has no such key: the
     *        object has no priority array, and an agent writes it without a priority
     * @param where the place of the entry in the file, {@code file:line:column}, for the messages
     */
    public record WriteGrant(String device, String object, List<Integer> priorities, String where) {

        /** Copies the list. */
        public WriteGrant {
            Objects.requireNonNull(device, "device");
            Objects.requireNonNull(object, "object");
            priorities = List.copyOf(priorities);
            Objects.requireNonNull(where, "where");
        }
    }

    /**
     * Reads a profile.
     *
     * @param name the name of the profile
     * @param text the YAML text
     * @param file the file, for the messages
     * @return the profile
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static SiteProfile parse(String name, String text, String file) {
        YamlMap root = Yaml.readMap(text, file);
        Optional<Network> network = root.map("network").map(SiteProfile::network);
        Optional<ForeignDeviceSettings> fd = root.map("foreign-device").map(SiteProfile::foreignDevice);
        Optional<ScSettings> sc = root.map("secure-connect").map(SiteProfile::secureConnect);
        Map<String, String> devices = new LinkedHashMap<>();
        Map<String, Point> points = new LinkedHashMap<>();
        root.map("aliases").ifPresent(a -> {
            a.map("devices").ifPresent(d -> {
                for (String key : d.keys()) {
                    devices.put(key, d.text(key).orElseThrow(() -> d.error("aliases.devices." + key + ": empty")));
                }
                d.noOtherKeys();
            });
            a.map("points").ifPresent(p -> {
                for (String key : p.keys()) {
                    YamlMap pm = p.map(key).orElseThrow(() -> p.error("aliases.points." + key + ": empty"));
                    String device = pm.text("device").orElseThrow(() -> pm.error("the key 'device' is missing"));
                    String object = pm.text("object").orElseThrow(() -> pm.error("the key 'object' is missing"));
                    pm.noOtherKeys();
                    points.put(key, new Point(device, object));
                }
                p.noOtherKeys();
            });
            a.noOtherKeys();
        });
        boolean readOnly = root.bool("read-only").orElse(false);
        OptionalInt priority = root.integer("default-priority", 1, 16);
        Optional<Duration> timeout = Optional.empty();
        OptionalInt retries = OptionalInt.empty();
        Optional<YamlMap> timeouts = root.map("timeouts");
        if (timeouts.isPresent()) {
            YamlMap t = timeouts.get();
            timeout = t.value("apdu").map(v -> Durations.parse(v.text())
                    .filter(d -> Durations.within(d, Limits.MIN_TIMEOUT, Limits.MAX_TIMEOUT))
                    .orElseThrow(() -> v.error("timeouts.apdu: expected a duration from 100ms to 60s")));
            retries = t.integer("retries", 0, Limits.MAX_RETRIES);
            t.noOtherKeys();
        }
        Map<String, SecretReference> passwords = new LinkedHashMap<>();
        root.map("passwords").ifPresent(p -> {
            for (String key : p.keys()) {
                p.map(key).ifPresent(m -> passwords.put(key, secretReference(m)));
            }
            p.noOtherKeys();
        });
        List<WriteGrant> agentWrites = new ArrayList<>();
        root.map("mcp").ifPresent(m -> {
            List<YamlValue> list = m.list("writable");
            if (list.size() > MAX_AGENT_WRITES) {
                throw m.error("mcp.writable: at most " + MAX_AGENT_WRITES + " entries");
            }
            for (YamlValue v : list) {
                agentWrites.add(writeGrant(v.map()));
            }
            m.noOtherKeys();
        });
        root.noOtherKeys();
        return new SiteProfile(name, network, fd, sc, devices, points, readOnly, priority, timeout, retries,
                passwords, agentWrites);
    }

    private static WriteGrant writeGrant(YamlMap w) {
        String device = w.text("device").orElseThrow(() -> w.error("mcp.writable: the key 'device' is missing"));
        String object = w.text("object").orElseThrow(() -> w.error("mcp.writable: the key 'object' is missing"));
        boolean without = !w.keys().contains("priorities");
        List<YamlValue> given = w.list("priorities");
        if (!without && given.isEmpty() || given.size() > 16) {
            throw w.error("mcp.writable: 'priorities' lists 1 to 16 write priorities, such as [8]; leave the key out "
                    + "for an object without a priority array");
        }
        List<Integer> priorities = new ArrayList<>();
        for (YamlValue p : given) {
            int n;
            try {
                n = Integer.parseInt(p.text());
            } catch (NumberFormatException e) {
                n = 0;
            }
            if (n < 1 || n > 16) {
                throw p.error("mcp.writable: a priority is an integer from 1 to 16");
            }
            if (priorities.contains(n)) {
                throw p.error("mcp.writable: the priority " + n + " is given twice");
            }
            priorities.add(n);
        }
        w.noOtherKeys();
        return new WriteGrant(device, object, priorities, w.where());
    }

    /**
     * Reads a BACnet/SC file: the {@code secure-connect} section of a profile, alone.
     *
     * @param text the YAML text
     * @param file the file, for the messages
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static ScSettings parseSecureConnect(String text, String file) {
        return secureConnect(Yaml.readMap(text, file));
    }

    /**
     * Reads a {@code network} section, as a profile or a {@code serve} configuration has it.
     *
     * @param m the section
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static Network network(YamlMap m) {
        Network n = new Network(m.text("bind"), m.integer("port", 0, 65_535), m.text("broadcast"),
                m.text("multicast"));
        m.noOtherKeys();
        return n;
    }

    /**
     * Reads a {@code foreign-device} section, as a profile or a {@code serve} configuration has it.
     *
     * @param m the section
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static ForeignDeviceSettings foreignDevice(YamlMap m) {
        String bbmd = m.text("bbmd").orElseThrow(() -> m.error("foreign-device: the key 'bbmd' is missing"));
        int ttl = m.integer("ttl", Limits.MIN_TTL, Limits.MAX_TTL).orElse(Limits.DEFAULT_TTL);
        m.noOtherKeys();
        return new ForeignDeviceSettings(bbmd, ttl);
    }

    /**
     * Reads a {@code secure-connect} section, as a profile or a {@code serve} configuration has it.
     *
     * @param m the section
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a key or a value that is not valid
     */
    public static ScSettings secureConnect(YamlMap m) {
        List<String> hubs = new ArrayList<>();
        for (YamlValue v : m.list("hubs")) {
            hubs.add(v.text());
        }
        if (hubs.isEmpty() || hubs.size() > 2) {
            throw m.error("secure-connect.hubs: give the primary hub, and at most one failover hub");
        }
        String certificate = m.text("certificate").orElseThrow(() -> m.error("secure-connect: 'certificate' is "
                + "missing"));
        YamlMap key = m.map("key").orElseThrow(() -> m.error("secure-connect: 'key' is missing"));
        SecretReference ref = secretReference(key);
        if (!(ref instanceof SecretReference.FromFile file)) {
            throw key.error("secure-connect.key: the private key comes from a file: { file: <path> }");
        }
        List<String> ca = new ArrayList<>();
        for (YamlValue v : m.list("ca")) {
            ca.add(v.text());
        }
        Optional<UUID> uuid = m.value("device-uuid").map(v -> {
            try {
                return UUID.fromString(v.text());
            } catch (IllegalArgumentException e) {
                throw v.error("secure-connect.device-uuid: expected a UUID");
            }
        });
        m.noOtherKeys();
        return new ScSettings(hubs, certificate, file.path(), ca, uuid);
    }

    /** A reference to a secret: {@code { file: path }}, {@code { env: NAME }} or {@code { prompt: true }}. */
    public static SecretReference secretReference(YamlMap m) {
        Optional<String> file = m.text("file");
        Optional<String> env = m.text("env");
        Optional<Boolean> prompt = m.bool("prompt");
        m.noOtherKeys();
        int given = (file.isPresent() ? 1 : 0) + (env.isPresent() ? 1 : 0) + (prompt.orElse(false) ? 1 : 0);
        if (given != 1) {
            throw m.error("a secret comes from one of: { file: <path> }, { env: <NAME> }, { prompt: true }");
        }
        if (file.isPresent()) {
            return new SecretReference.FromFile(file.get());
        }
        return env.<SecretReference>map(SecretReference.FromEnv::new).orElse(new SecretReference.FromPrompt());
    }

    /** Where a secret comes from. The profile never holds the secret itself. */
    public sealed interface SecretReference {
        /**
         * A file that holds the secret.
         *
         * @param path the file
         */
        record FromFile(String path) implements SecretReference {
        }

        /**
         * An environment variable that holds the secret.
         *
         * @param name the variable
         */
        record FromEnv(String name) implements SecretReference {
        }

        /** A prompt on the terminal. */
        record FromPrompt() implements SecretReference {
        }
    }
}
