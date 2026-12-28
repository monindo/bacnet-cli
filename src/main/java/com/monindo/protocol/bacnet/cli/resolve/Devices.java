package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeSet;
import java.util.concurrent.locks.Lock;

/**
 * Devices as the user writes them: an instance ({@code 1001}), {@code @Name} (the Object_Name of the Device object),
 * an alias of the site profile, or an address ({@code 192.0.2.30}, {@code 192.0.2.30:47809}, {@code [2001:db8::1]},
 * {@code sc:<VMAC>}, {@code link:<MAC>}), with a remote network and MAC as an option. A command that changes a device
 * finds it on the network again: it does not trust the cache.
 */
public final class Devices {

    /** The largest APDU that the CLI assumes for a device behind a router, when it registers the device. */
    public static final int REMOTE_APDU = 480;
    /** The largest APDU that the CLI assumes for a local device, when it registers the device. */
    public static final int LOCAL_APDU = 1476;

    private final Context context;

    /**
     * A device that the CLI found.
     *
     * @param device the device
     * @param input what the user wrote, for the messages
     */
    public record Target(DeviceIdentifier device, String input) {
        /** Checks the components. */
        public Target {
            Objects.requireNonNull(device, "device");
            Objects.requireNonNull(input, "input");
        }
    }

    /**
     * The remote part of an address: the network number behind the router, and the MAC of the device on it.
     *
     * @param network the network number, 1 to 65534
     * @param mac the MAC address, 1 to 6 octets
     */
    public record Remote(int network, byte[] mac) {
        /** Copies the MAC. */
        public Remote {
            mac = mac.clone();
        }

        @Override
        public byte[] mac() {
            return mac.clone();
        }
    }

    /**
     * The resolver of one run.
     *
     * @param context the run
     */
    public Devices(Context context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    /**
     * Finds a device.
     *
     * @param text what the user wrote
     * @param forChange whether the command will change the device: the cache is not used
     * @param remote the remote network and MAC ({@code --network} and {@code --mac}), only with an address
     * @return the device; the client knows its address when the text was an address
     * @throws CliException with {@link ExitCode#USAGE} for a text that is not a device or a name that matches two
     *         devices, with {@link ExitCode#NO_ANSWER} for a name or an address that no device answers to
     * @throws BACnetException the failure of a request to find the device
     * @throws InterruptedException if the thread is interrupted
     */
    public Target resolve(String text, boolean forChange, Optional<Remote> remote)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        String t = text.strip();
        Optional<String> alias = session.profile().map(SiteProfile::deviceAliases).map(m -> m.get(t));
        String value = alias.orElse(t);
        if (value.matches("[0-9]{1,7}")) {
            rejectRemote(remote, text);
            DeviceIdentifier device = instance(value, text);
            session.claim(device, Optional.empty(), forChange);
            return new Target(device, text);
        }
        if (value.startsWith("@")) {
            rejectRemote(remote, text);
            DeviceIdentifier device = byName(value.substring(1), forChange);
            session.claim(device, Optional.empty(), forChange);
            return new Target(device, text);
        }
        return new Target(byAddress(address(value, remote), text), text);
    }

    /**
     * Finds a device, also one that answers no question because its communication is disabled: with its address and its
     * instance, nothing is asked.
     *
     * @param text what the user wrote
     * @param remote the remote network and MAC, only with an address
     * @param instance the instance of the device at the address, or {@code null} to ask the device
     * @return the device
     * @throws CliException as {@link #resolve(String, boolean, Optional)}, and with {@link ExitCode#USAGE} for an
     *         instance that is out of range or does not go with an address
     * @throws BACnetException the failure of a request to find the device
     * @throws InterruptedException if the thread is interrupted
     */
    public Target resolveSilent(String text, Optional<Remote> remote, Integer instance) throws BACnetException,
            InterruptedException {
        if (instance == null) {
            return resolve(text, true, remote);
        }
        if (instance < 0 || instance >= ObjectIdentifier.WILDCARD_INSTANCE) {
            throw new CliException(ExitCode.USAGE, "--instance: must be 0 to "
                    + (ObjectIdentifier.WILDCARD_INSTANCE - 1));
        }
        String t = text.strip();
        String value = context.session().profile().map(SiteProfile::deviceAliases).map(m -> m.get(t)).orElse(t);
        if (value.matches("[0-9]{1,7}") || value.startsWith("@")) {
            throw new CliException(ExitCode.USAGE, "--instance goes with the address of the device, not with '"
                    + Text.escape(text) + "'");
        }
        BACnetAddress address = address(value, remote);
        DeviceIdentifier device = DeviceIdentifier.of(instance);
        context.session().claim(device, Optional.of(address), true);
        context.session().client().registerDevice(device, address, address.isRemote() ? REMOTE_APDU : LOCAL_APDU);
        return new Target(device, text);
    }

    private static void rejectRemote(Optional<Remote> remote, String text) {
        if (remote.isPresent()) {
            throw new CliException(ExitCode.USAGE, "--network and --mac go with an address, not with '"
                    + Text.escape(text) + "'");
        }
    }

    private static DeviceIdentifier instance(String value, String text) {
        int n = Integer.parseInt(value);
        if (n >= ObjectIdentifier.WILDCARD_INSTANCE) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(text) + "': a device instance is 0 to "
                    + (ObjectIdentifier.WILDCARD_INSTANCE - 1));
        }
        return DeviceIdentifier.of(n);
    }

    private DeviceIdentifier byName(String name, boolean forChange) throws BACnetException, InterruptedException {
        if (name.isEmpty()) {
            throw new CliException(ExitCode.USAGE, "'@' needs a device name after it");
        }
        Session session = context.session();
        if (!forChange) {
            List<SiteCache.Device> cached = session.cachedDevices().stream()
                    .filter(d -> d.name().filter(name::equals).isPresent()).toList();
            if (cached.size() == 1) {
                return DeviceIdentifier.of(cached.get(0).instance());
            }
            if (cached.size() > 1) {
                throw ambiguous(name, cached.stream().map(SiteCache.Device::instance).toList());
            }
        }
        BACnetClient client = session.client();
        context.trace("Who-Has " + Text.oneLine(name));
        List<ObjectLocation> found = session.await(client.whoHas(name, Limits.DISCOVER_WAIT), Limits.DISCOVER_WAIT);
        TreeSet<Integer> devices = new TreeSet<>();
        for (ObjectLocation l : found) {
            if (l.object().type().equals(ObjectType.DEVICE) && name.equals(l.objectName())) {
                devices.add(l.device().instance());
            }
        }
        if (devices.isEmpty()) {
            throw new CliException(ExitCode.NO_ANSWER, "no device has the name '" + Text.escape(name) + "': run "
                    + "'bacnet discover' to see the devices");
        }
        if (devices.size() > 1) {
            throw ambiguous(name, new ArrayList<>(devices));
        }
        int instance = devices.first();
        session.cacheDeviceName(instance, name);
        return DeviceIdentifier.of(instance);
    }

    private static CliException ambiguous(String name, List<Integer> instances) {
        return new CliException(ExitCode.USAGE, "the name '" + Text.escape(name) + "' matches " + instances.size()
                + " devices: " + instances.stream().limit(32).map(String::valueOf).toList()
                + ". Give the device instance");
    }

    /**
     * Reads an address.
     *
     * @param value the address: {@code host[:port]}, {@code [v6][:port]}, {@code sc:<hex>} or {@code link:<hex>}
     * @param remote the remote network and MAC, if any
     * @return the address
     * @throws CliException with {@link ExitCode#USAGE} if the text is not an address
     */
    public static BACnetAddress address(String value, Optional<Remote> remote) {
        BACnetAddress base;
        HexFormat hex = HexFormat.of();
        try {
            if (value.startsWith("sc:")) {
                base = BACnetAddress.sc(hex.parseHex(value.substring(3)));
            } else if (value.startsWith("link:")) {
                base = BACnetAddress.link(hex.parseHex(value.substring(5)));
            } else {
                Addresses.HostPort hp = Addresses.literalWithPort(value, "device");
                base = BACnetAddress.ip(new InetSocketAddress(hp.address(),
                        hp.port().orElse(NetworkSettings.DEFAULT_PORT)));
            }
            if (remote.isPresent()) {
                return BACnetAddress.remote(base, remote.get().network(), remote.get().mac());
            }
            return base;
        } catch (IllegalArgumentException e) {
            throw new CliException(ExitCode.USAGE, "'" + Text.escape(value) + "' is not a device: give an instance "
                    + "(1001), @Name, an alias of the site, or an address (192.0.2.30, 192.0.2.30:47809)");
        }
    }

    /**
     * Finds the instance of the device at an address: reads the Object_Identifier of the wildcard Device object
     * there, then registers the device at the address.
     */
    private DeviceIdentifier byAddress(BACnetAddress address, String text) throws BACnetException,
            InterruptedException {
        Session session = context.session();
        BACnetClient client = session.client();
        DeviceIdentifier wildcard = DeviceIdentifier.of(ObjectIdentifier.WILDCARD_INSTANCE);
        int apdu = address.isRemote() ? REMOTE_APDU : LOCAL_APDU;
        BACnetValue id;
        Lock lookup = session.lookupLock();
        lookup.lockInterruptibly();
        try {
            client.registerDevice(wildcard, address, apdu);
            context.trace("ReadProperty device," + ObjectIdentifier.WILDCARD_INSTANCE + " object-identifier at "
                    + address);
            id = session.await(client.readProperty(wildcard, wildcard.objectIdentifier(),
                    PropertyIdentifier.OBJECT_IDENTIFIER));
        } finally {
            client.forgetDevice(wildcard);
            lookup.unlock();
        }
        if (!(id instanceof BACnetValue.ObjectId oid) || !oid.value().type().equals(ObjectType.DEVICE)
                || oid.value().instance() == ObjectIdentifier.WILDCARD_INSTANCE) {
            throw new CliException(ExitCode.DEVICE_ERROR, "the device at " + Text.escape(text) + " did not give its "
                    + "Device object identifier");
        }
        DeviceIdentifier device = DeviceIdentifier.of(oid.value().instance());
        session.claim(device, Optional.of(address), false);
        client.registerDevice(device, address, apdu);
        return device;
    }

    /**
     * The remote part of an address from the options.
     *
     * @param network {@code --network}, or empty
     * @param mac {@code --mac} in hexadecimal, or {@code null}
     * @return the remote part, or empty when neither option is given
     * @throws CliException with {@link ExitCode#USAGE} if only one is given, or a value is out of range
     */
    public static Optional<Remote> remote(OptionalInt network, String mac) {
        if (network.isEmpty() && mac == null) {
            return Optional.empty();
        }
        if (network.isEmpty() || mac == null) {
            throw new CliException(ExitCode.USAGE, "--network and --mac go together");
        }
        if (network.getAsInt() < 1 || network.getAsInt() > 65_534) {
            throw new CliException(ExitCode.USAGE, "--network: must be 1 to 65534");
        }
        if (!mac.matches("([0-9A-Fa-f]{2}){1,6}")) {
            throw new CliException(ExitCode.USAGE, "--mac: 1 to 6 octets in hexadecimal, such as 0a");
        }
        return Optional.of(new Remote(network.getAsInt(), HexFormat.of().parseHex(mac)));
    }
}
