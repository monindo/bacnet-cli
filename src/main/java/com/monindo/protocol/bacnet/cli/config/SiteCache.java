package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The cache of one site: the devices that a discovery found, and the object lists that were read, with their names.
 * Name resolution and completion use it. It is data, never trusted for a change: a command that changes a device
 * finds the device again. Bounded: {@value Limits#CACHE_DEVICES} devices, {@value Limits#CACHE_OBJECTS} objects for
 * each device, {@value Limits#CACHE_BYTES} bytes; an entry older than {@link Limits#CACHE_AGE} is not used. A file
 * that is damaged or too large is ignored, and replaced at the next save. Not thread-safe.
 */
public final class SiteCache {

    /** The schema of the cache file. */
    public static final String SCHEMA = "bacnet-cli/cache/1";
    /** The cache file name when no site profile is used. */
    public static final String NO_SITE = "@none";

    private final Path file;
    private final Clock clock;
    private final Map<Integer, Device> devices = new TreeMap<>();
    private final Map<Integer, ObjectList> objects = new TreeMap<>();
    private boolean refresh;
    /** The state of the file at the last read or write: another state is the work of another command. */
    private String known = "";
    /** One writer at a time in this process: several commands can run in it. */
    private static final Object WRITER = new Object();

    /**
     * A device of the cache.
     *
     * @param instance the device instance
     * @param address the address
     * @param name the Object_Name of the Device object, when it was read
     * @param vendorId the vendor identifier, or -1
     * @param maxApdu the largest APDU that the device accepts
     * @param segmentation the segmentation that the device supports, by its name
     * @param seen when the device answered
     */
    public record Device(int instance, BACnetAddress address, Optional<String> name, int vendorId, int maxApdu,
            String segmentation, Instant seen) {
    }

    /**
     * The objects of a device, as they were read.
     *
     * @param read when the list was read
     * @param entries the objects and their names
     */
    public record ObjectList(Instant read, List<Entry> entries) {
        /** Copies the list. */
        public ObjectList {
            entries = List.copyOf(entries);
        }
    }

    /**
     * An object of a device.
     *
     * @param object the object
     * @param name its Object_Name, when it was read
     */
    public record Entry(ObjectIdentifier object, Optional<String> name) {
    }

    private SiteCache(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    /**
     * Reads the cache of a site. A missing, damaged or too large file gives an empty cache.
     *
     * @param dir the cache directory
     * @param site the site name, or {@link #NO_SITE}
     * @param clock the clock that dates the entries
     * @param refresh whether to ignore the file ({@code --refresh}); the next save replaces it
     * @return the cache
     */
    public static SiteCache load(Path dir, String site, Clock clock, boolean refresh) {
        SiteCache c = new SiteCache(dir.resolve(site + ".json"), clock);
        c.refresh = refresh;
        if (refresh || !Files.isRegularFile(c.file)) {
            return c;
        }
        c.known = c.stamp();
        try {
            c.read(JsonReader.readObject(SecureFiles.read(c.file, Limits.CACHE_BYTES)));
        } catch (IOException | JsonException | RuntimeException e) {
            c.devices.clear();
            c.objects.clear();
        }
        return c;
    }

    /** The cache file. */
    public Path file() {
        return file;
    }

    /** Whether {@code --refresh} was given: the cache is not used for names. */
    public boolean refreshed() {
        return refresh;
    }

    /** The devices that are not older than the age limit, by instance. */
    public List<Device> devices() {
        Instant oldest = clock.instant().minus(Limits.CACHE_AGE);
        return devices.values().stream().filter(d -> !d.seen().isBefore(oldest)).toList();
    }

    /** A device that is not older than the age limit. */
    public Optional<Device> device(int instance) {
        return devices().stream().filter(d -> d.instance() == instance).findFirst();
    }

    /** The object list of a device, when it is not older than the age limit. */
    public Optional<ObjectList> objects(int instance) {
        ObjectList l = objects.get(instance);
        if (l == null || l.read().isBefore(clock.instant().minus(Limits.CACHE_AGE))) {
            return Optional.empty();
        }
        return Optional.of(l);
    }

    /**
     * Adds or replaces devices. Beyond {@value Limits#CACHE_DEVICES} devices, the oldest go.
     *
     * @param found the devices
     * @return whether the limit was reached
     */
    public boolean putDevices(List<Device> found) {
        for (Device d : found) {
            Device old = devices.get(d.instance());
            Optional<String> name = d.name().isPresent() || old == null ? d.name() : old.name();
            devices.put(d.instance(), new Device(d.instance(), d.address(), name, d.vendorId(), d.maxApdu(),
                    d.segmentation(), d.seen()));
        }
        if (devices.size() <= Limits.CACHE_DEVICES) {
            return false;
        }
        List<Device> byAge = new ArrayList<>(devices.values());
        byAge.sort(Comparator.comparing(Device::seen));
        for (int i = 0; i < byAge.size() - Limits.CACHE_DEVICES; i++) {
            devices.remove(byAge.get(i).instance());
            objects.remove(byAge.get(i).instance());
        }
        return true;
    }

    /**
     * Sets the Object_Name of a device that is in the cache.
     *
     * @param instance the device
     * @param name the name
     */
    public void nameDevice(int instance, String name) {
        Device d = devices.get(instance);
        if (d != null) {
            devices.put(instance, new Device(instance, d.address(), Optional.of(name), d.vendorId(), d.maxApdu(),
                    d.segmentation(), d.seen()));
        }
    }

    /**
     * Sets the object list of a device. Beyond {@value Limits#CACHE_OBJECTS} objects, the rest is not kept.
     *
     * @param instance the device
     * @param entries the objects
     * @return whether the limit was reached
     */
    public boolean putObjects(int instance, List<Entry> entries) {
        boolean cut = entries.size() > Limits.CACHE_OBJECTS;
        objects.put(instance, new ObjectList(clock.instant(), cut ? entries.subList(0, Limits.CACHE_OBJECTS)
                : entries));
        return cut;
    }

    /**
     * Writes the cache file, mode 0600. A file larger than {@value Limits#CACHE_BYTES} bytes is not written.
     *
     * @return whether the file was written
     * @throws IOException if the file cannot be written
     */
    public boolean save() throws IOException {
        synchronized (WRITER) {
            if (!refresh && Files.isRegularFile(file) && !stamp().equals(known)) {
                Path dir = Objects.requireNonNull(file.getParent(), "directory");
                String name = Objects.requireNonNull(file.getFileName(), "name").toString();
                merge(load(dir, name.substring(0, name.length() - ".json".length()), clock, false));
            }
            String text = Json.write(toJson(), false);
            if (text.length() > Limits.CACHE_BYTES) {
                return false;
            }
            SecureFiles.write(file, text + "\n");
            known = stamp();
            return true;
        }
    }

    /** The time and the size of the file, or an empty text when it cannot be read. */
    private String stamp() {
        try {
            return Files.getLastModifiedTime(file) + " " + Files.size(file);
        } catch (IOException e) {
            return "";
        }
    }

    /** Takes what another command found in the meantime: the newer entry of each device wins. */
    private void merge(SiteCache other) {
        List<Device> newer = new ArrayList<>();
        for (Device d : other.devices.values()) {
            Device own = devices.get(d.instance());
            if (own == null || own.seen().isBefore(d.seen())) {
                newer.add(d);
            } else if (own.name().isEmpty() && d.name().isPresent()) {
                nameDevice(d.instance(), d.name().get());
            }
        }
        other.objects.forEach((instance, list) -> {
            ObjectList own = objects.get(instance);
            if (own == null || own.read().isBefore(list.read())) {
                objects.put(instance, list);
            }
        });
        putDevices(newer);
    }

    private Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", SCHEMA);
        List<Object> ds = new ArrayList<>();
        for (Device d : devices.values()) {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("instance", d.instance());
            j.put("address", address(d.address()));
            j.put("name", d.name().orElse(null));
            j.put("vendorId", d.vendorId());
            j.put("maxApdu", d.maxApdu());
            j.put("segmentation", d.segmentation());
            j.put("seen", d.seen().toString());
            ds.add(j);
        }
        m.put("devices", ds);
        Map<String, Object> os = new LinkedHashMap<>();
        for (Map.Entry<Integer, ObjectList> e : objects.entrySet()) {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("read", e.getValue().read().toString());
            List<Object> list = new ArrayList<>();
            for (Entry en : e.getValue().entries()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("type", en.object().type().value());
                o.put("instance", en.object().instance());
                o.put("name", en.name().orElse(null));
                list.add(o);
            }
            j.put("objects", list);
            os.put(Integer.toString(e.getKey()), j);
        }
        m.put("objects", os);
        return m;
    }

    private void read(Map<String, Object> m) {
        if (!SCHEMA.equals(m.get("schema"))) {
            return;
        }
        for (Object o : (List<?>) m.get("devices")) {
            Map<?, ?> j = (Map<?, ?>) o;
            Device d = new Device(integer(j.get("instance")), address((Map<?, ?>) j.get("address")),
                    Optional.ofNullable((String) j.get("name")), integer(j.get("vendorId")),
                    integer(j.get("maxApdu")), (String) Objects.requireNonNull(j.get("segmentation")),
                    instant(j.get("seen")));
            if (devices.size() < Limits.CACHE_DEVICES) {
                devices.put(d.instance(), d);
            }
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("objects")).entrySet()) {
            Map<?, ?> j = (Map<?, ?>) e.getValue();
            List<Entry> entries = new ArrayList<>();
            for (Object o : (List<?>) j.get("objects")) {
                Map<?, ?> en = (Map<?, ?>) o;
                if (entries.size() < Limits.CACHE_OBJECTS) {
                    entries.add(new Entry(new ObjectIdentifier(ObjectType.of(integer(en.get("type"))),
                            integer(en.get("instance"))), Optional.ofNullable((String) en.get("name"))));
                }
            }
            objects.put(Integer.parseInt((String) e.getKey()), new ObjectList(instant(j.get("read")), entries));
        }
    }

    private static int integer(Object o) {
        long v = (Long) o;
        if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("out of range");
        }
        return (int) v;
    }

    private static Instant instant(Object o) {
        try {
            return Instant.parse((String) o);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("not a time", e);
        }
    }

    /** The JSON form of an address: {@code ip}, {@code sc} or {@code link}, and {@code network} and {@code mac}. */
    public static Map<String, Object> address(BACnetAddress a) {
        Map<String, Object> m = new LinkedHashMap<>();
        HexFormat hex = HexFormat.of();
        if (a.isSecureConnect()) {
            m.put("sc", hex.formatHex(a.vmac()));
        } else if (a.linkMac() != null) {
            m.put("link", hex.formatHex(a.linkMac()));
        } else {
            InetSocketAddress s = a.socketAddress();
            m.put("ip", s.getAddress().getHostAddress());
            m.put("port", s.getPort());
        }
        if (a.isRemote()) {
            m.put("network", a.network());
            m.put("mac", hex.formatHex(a.mac()));
        }
        return m;
    }

    /**
     * An address from its JSON form.
     *
     * @param m the JSON form
     * @return the address
     * @throws IllegalArgumentException if the form is not valid
     */
    public static BACnetAddress address(Map<?, ?> m) {
        HexFormat hex = HexFormat.of();
        BACnetAddress base;
        if (m.get("sc") instanceof String sc) {
            base = BACnetAddress.sc(hex.parseHex(sc));
        } else if (m.get("link") instanceof String link) {
            base = BACnetAddress.link(hex.parseHex(link));
        } else {
            String ip = (String) Objects.requireNonNull(m.get("ip"));
            try {
                base = BACnetAddress.ip(InetAddress.getByName(Addresses.literal(ip, "cache").getHostAddress()),
                        integer(m.get("port")));
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException("not an address", e);
            }
        }
        if (m.get("network") != null) {
            return BACnetAddress.remote(base, integer(m.get("network")), hex.parseHex((String) m.get("mac")));
        }
        return base;
    }
}
