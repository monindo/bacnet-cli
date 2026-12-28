package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.cli.config.Addresses;
import com.monindo.protocol.bacnet.cli.config.Dirs;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.NetworkSettings;
import com.monindo.protocol.bacnet.cli.config.Profiles;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.safety.AuditTrail;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.Blocking;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.ForeignDevice;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The session of one run: the site profile, the network settings, the client, the cache and the audit trail. Each is
 * made when a command first asks for it, and {@link #close()} releases them. Not thread-safe.
 */
public final class Session implements AutoCloseable {

    /** The most address changes that a run keeps. */
    public static final int MAX_ADDRESS_CHANGES = 1000;
    /** The most anomaly report identifiers that a run keeps. */
    public static final int MAX_REPORT_IDS = 64;
    private static final Pattern REPORT_ID = Pattern.compile("\\(report ([0-9a-f]{8})\\)$");
    private final List<DiagnosticEvent> addressChanges = new ArrayList<>();

    /** The environment variable that names the site. */
    public static final String SITE_ENV = "BACNET_SITE";
    /** The environment variable that turns the read-only lock on. */
    public static final String READ_ONLY_ENV = "BACNET_READ_ONLY";

    private final Context context;
    private final Dirs dirs;
    private final String id = UUID.randomUUID().toString();
    private Optional<SiteProfile> profile;
    private NetworkSettings settings;
    // The shutdown hook closes these from its own thread.
    private final AtomicReference<BACnetNode> node = new AtomicReference<>();
    private final AtomicReference<BACnetClient> client = new AtomicReference<>();
    private SiteCache cache;
    private AuditTrail audit;
    private Runnable unhook = () -> { };
    private final List<Runnable> stopActions = new CopyOnWriteArrayList<>();
    private final Set<String> reportIds = new LinkedHashSet<>();
    private volatile boolean anomalyReports;
    private final Consumer<DiagnosticEvent> listener = this::event;

    Session(Context context) {
        this.context = context;
        this.dirs = Dirs.of(context.host());
    }

    /** The random identifier of this run: the session of the audit trail. */
    public String id() {
        return id;
    }

    /** The directories of the CLI. */
    public Dirs dirs() {
        return dirs;
    }

    /**
     * The site profile: {@code --site}, else {@code BACNET_SITE}, else the default site.
     *
     * @return the profile, or empty when no site is chosen
     * @throws CliException with {@link ExitCode#USAGE} if the chosen profile does not exist or is not valid
     */
    public Optional<SiteProfile> profile() {
        if (profile == null) {
            Profiles profiles = new Profiles(dirs);
            Optional<String> name = Optional.ofNullable(context.options().site())
                    .or(() -> context.host().sharedClient().isPresent() ? Optional.empty() // the owner chose the site
                            : context.host().env(SITE_ENV).or(profiles::defaultSite));
            profile = name.map(profiles::load);
        }
        return profile;
    }

    /** The name of the cache file of this run: the site, or {@link SiteCache#NO_SITE}. */
    public String siteName() {
        return profile().map(SiteProfile::name).orElse(SiteCache.NO_SITE);
    }

    /**
     * Whether every change is refused: {@code --read-only}, {@code BACNET_READ_ONLY=1}, or {@code read-only: true}
     * in the profile.
     *
     * @return the reason of the lock, or empty when changes are allowed
     */
    public Optional<String> readOnlyReason() {
        if (context.options().readOnly()) {
            return Optional.of("--read-only is given");
        }
        Optional<String> env = context.host().env(READ_ONLY_ENV);
        if (env.isPresent() && (env.get().equals("1") || Ascii.equalsIgnoreCase(env.get(), "true"))) {
            return Optional.of(READ_ONLY_ENV + " is set");
        }
        if (profile().map(SiteProfile::readOnly).orElse(false)) {
            return Optional.of("the site profile '" + profile().get().name() + "' is read-only; only an edit of the "
                    + "profile file removes the lock");
        }
        return Optional.empty();
    }

    /** The write priority of the profile, when it has one. */
    public OptionalInt defaultPriority() {
        return profile().map(SiteProfile::defaultPriority).orElse(OptionalInt.empty());
    }

    /**
     * The network settings, after the order of precedence: option, profile, default.
     *
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a value that is not valid
     */
    public NetworkSettings network() {
        if (settings == null) {
            settings = resolveNetwork();
        }
        return settings;
    }

    /**
     * The network settings of {@code serve}: each section of its configuration file takes the place of the same
     * section of the site profile. The options still come first.
     *
     * @param network the {@code network} section of the file
     * @param foreignDevice the {@code foreign-device} section of the file
     * @param secureConnect the {@code secure-connect} section of the file
     * @param base the directory of the file: the relative paths of its {@code secure-connect} section start there
     * @return the settings
     * @throws CliException with {@link ExitCode#USAGE} for a setting that is not valid
     */
    public NetworkSettings network(Optional<SiteProfile.Network> network,
            Optional<SiteProfile.ForeignDeviceSettings> foreignDevice, Optional<SiteProfile.ScSettings> secureConnect,
            Path base) {
        Sections s = new Sections(network.or(() -> profile().flatMap(SiteProfile::network)),
                foreignDevice.or(() -> profile().flatMap(SiteProfile::foreignDevice)),
                secureConnect.isPresent() ? secureConnect : profile().flatMap(SiteProfile::secureConnect),
                secureConnect.isPresent() ? base : dirs.sites());
        return resolveNetwork(s);
    }

    /** The network sections of a profile or of a {@code serve} file, and the directory of their relative paths. */
    private record Sections(Optional<SiteProfile.Network> network,
            Optional<SiteProfile.ForeignDeviceSettings> foreignDevice, Optional<SiteProfile.ScSettings> secureConnect,
            Path base) {
    }

    private NetworkSettings resolveNetwork() {
        return resolveNetwork(new Sections(profile().flatMap(SiteProfile::network),
                profile().flatMap(SiteProfile::foreignDevice), profile().flatMap(SiteProfile::secureConnect),
                dirs.sites()));
    }

    private NetworkSettings resolveNetwork(Sections sections) {
        RootCommand o = context.options();
        Optional<SiteProfile.Network> pn = sections.network();
        Optional<InetAddress> bind = Optional.ofNullable(o.bind()).or(() -> pn.flatMap(SiteProfile.Network::bind))
                .map(b -> Addresses.literal(b, "--bind"));
        int port = o.port() != null ? o.port() : pn.map(n -> n.port().orElse(NetworkSettings.DEFAULT_PORT))
                .orElse(NetworkSettings.DEFAULT_PORT);
        if (port < 0 || port > 65_535) {
            throw new CliException(ExitCode.USAGE, "--port: the port must be 0 to 65535");
        }
        Optional<Addresses.HostPort> broadcast = Optional.ofNullable(o.broadcast())
                .or(() -> pn.flatMap(SiteProfile.Network::broadcast))
                .map(b -> Addresses.literalWithPort(b, "--broadcast"));
        Optional<InetAddress> multicast = pn.flatMap(SiteProfile.Network::multicast)
                .map(m -> Addresses.literal(m, "network.multicast"));
        Optional<ForeignDevice> fd = foreignDevice(o, sections);
        Optional<SecureConnect> sc = secureConnect(o, sections);
        Duration timeout = Optional.ofNullable(o.timeout()).map(t -> Durations.parse(t).orElseThrow(
                () -> new CliException(ExitCode.USAGE, "--timeout: '" + Text.escape(t) + "' is not a duration")))
                .or(() -> profile().flatMap(SiteProfile::timeout)).orElse(Limits.TIMEOUT);
        if (!Durations.within(timeout, Limits.MIN_TIMEOUT, Limits.MAX_TIMEOUT)) {
            throw new CliException(ExitCode.USAGE, "--timeout: must be 100ms to 60s");
        }
        int retries = o.retries() != null ? o.retries()
                : profile().map(p -> p.retries().orElse(Limits.RETRIES)).orElse(Limits.RETRIES);
        if (retries < 0 || retries > Limits.MAX_RETRIES) {
            throw new CliException(ExitCode.USAGE, "--retries: must be 0 to " + Limits.MAX_RETRIES);
        }
        return new NetworkSettings(bind, port, broadcast.map(Addresses.HostPort::address),
                broadcast.map(Addresses.HostPort::port).orElse(OptionalInt.empty()), multicast, fd, sc, timeout,
                retries, o.anomalyReports());
    }

    private Optional<ForeignDevice> foreignDevice(RootCommand o, Sections sections) {
        if (o.bbmd() != null) {
            int ttl = o.ttl() != null ? o.ttl() : Limits.DEFAULT_TTL;
            if (ttl < Limits.MIN_TTL || ttl > Limits.MAX_TTL) {
                throw new CliException(ExitCode.USAGE, "--ttl: must be " + Limits.MIN_TTL + " to " + Limits.MAX_TTL
                        + " seconds");
            }
            return Optional.of(new ForeignDevice(Addresses.socket(o.bbmd(), NetworkSettings.DEFAULT_PORT, "--bbmd"),
                    Duration.ofSeconds(ttl)));
        }
        if (o.ttl() != null) {
            throw new CliException(ExitCode.USAGE, "--ttl needs --bbmd");
        }
        return sections.foreignDevice().map(f -> new ForeignDevice(
                Addresses.socket(f.bbmd(), NetworkSettings.DEFAULT_PORT, "foreign-device.bbmd"),
                Duration.ofSeconds(f.ttl())));
    }

    private Optional<SecureConnect> secureConnect(RootCommand o, Sections sections) {
        Optional<SiteProfile.ScSettings> sc;
        Path base;
        if (o.scProfile() != null) {
            Path file = Path.of(o.scProfile());
            String text;
            try {
                text = SecureFiles.read(file, Limits.MAX_CONFIG_BYTES);
            } catch (NoSuchFileException e) {
                throw new CliException(ExitCode.USAGE, "--sc-profile: no file " + file);
            } catch (IOException e) {
                throw new CliException(ExitCode.USAGE, "--sc-profile: " + file + " cannot be read: "
                        + Text.oneLine(e.getMessage()));
            }
            sc = Optional.of(SiteProfile.parseSecureConnect(text, file.toString()));
            base = file.toAbsolutePath().getParent();
        } else {
            sc = sections.secureConnect();
            base = sections.base();
        }
        if (sc.isEmpty()) {
            return Optional.empty();
        }
        SiteProfile.ScSettings s = sc.get();
        UUID uuid = s.deviceUuid().orElseThrow(() -> new CliException(ExitCode.USAGE, "secure-connect.device-uuid "
                + "is missing: add 'device-uuid: " + UUID.randomUUID() + "' and keep it; a node keeps its UUID"));
        try {
            SecureConnect.Builder b = SecureConnect.builder(URI.create(s.hubs().get(0)), uuid);
            if (s.hubs().size() > 1) {
                b.failoverHub(URI.create(s.hubs().get(1)));
            }
            List<Path> ca = new ArrayList<>();
            for (String c : s.ca()) {
                ca.add(base.resolve(c));
            }
            b.credentials(base.resolve(s.certificate()), base.resolve(s.key()), ca);
            return Optional.of(b.build());
        } catch (IllegalArgumentException e) {
            throw new CliException(ExitCode.USAGE, "secure-connect: " + Text.oneLine(e.getMessage()));
        }
    }

    /**
     * A node builder with the network settings, the timeouts and the anomaly reports of the run.
     *
     * @return the builder; the caller adds a Device identity if it needs one
     * @throws CliException with {@link ExitCode#USAGE} if the settings name no interface
     */
    public BACnetNode.Builder nodeBuilder() {
        NetworkSettings s = network();
        return context.host().network().builder(s).apduTimeout(s.timeout()).retries(s.retries())
                .anomalyReports(s.anomalyReports() || anomalyReports).diagnosticListener(this::event);
    }

    /**
     * Turns the anomaly reports of the libraries on for this run, as {@code --anomaly-reports} does. Call it before
     * the first call of {@link #client()}.
     *
     * @throws IllegalStateException if the client is open
     */
    public void reportAnomalies() {
        if (client.get() != null) {
            throw new IllegalStateException("the client is open");
        }
        anomalyReports = true;
    }

    /**
     * The identifiers of the anomaly reports that the diagnostic events of the run named, in order, without
     * duplicates. At most {@value #MAX_REPORT_IDS}.
     *
     * @return a copy of the identifiers
     */
    public Set<String> reportIds() {
        synchronized (reportIds) {
            return new LinkedHashSet<>(reportIds);
        }
    }

    /**
     * A diagnostic event of the node or the client: a {@code warning:} line on standard error for a failure of the
     * local side, and a trace line with {@code --verbose} for each other event. The detail is device text: it is
     * escaped.
     */
    private void event(DiagnosticEvent e) {
        Matcher m = REPORT_ID.matcher(e.detail());
        if (m.find()) {
            synchronized (reportIds) {
                if (reportIds.size() < MAX_REPORT_IDS) {
                    reportIds.add(m.group(1));
                }
            }
        }
        if (e.kind() == DiagnosticEvent.Kind.DEVICE_ADDRESS_CHANGED) {
            synchronized (addressChanges) {
                if (addressChanges.size() < MAX_ADDRESS_CHANGES) {
                    addressChanges.add(e);
                }
            }
        }
        context.libraryEvent(e);
    }

    /**
     * The events of the run where a known device answered from a new address: two devices with one instance, or a
     * device that moved. At most {@value #MAX_ADDRESS_CHANGES}.
     *
     * @return a copy of the events, in order
     */
    public List<DiagnosticEvent> changedAddresses() {
        synchronized (addressChanges) {
            return List.copyOf(addressChanges);
        }
    }

    /**
     * The client of the run, connected. The first call opens the socket.
     *
     * @return the client
     * @throws CliException with {@link ExitCode#USAGE} if the settings do not agree, with {@link ExitCode#INTERNAL}
     *         if the socket cannot be opened
     */
    public BACnetClient client() {
        BACnetClient open = client.get();
        if (open != null) {
            return open;
        }
        Optional<SharedClient> shared = context.host().sharedClient();
        if (shared.isPresent()) {
            return borrow(shared.get());
        }
        BACnetNode n;
        try {
            n = nodeBuilder().build();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: "
                    + Text.oneLine(e.getMessage()));
        }
        node.set(n);
        BACnetClient c = BACnetClient.builder().node(n).diagnosticListener(this::event)
                .limits(ClientLimits.builder().maxObjectListSize(Limits.MAX_OBJECTS).build()).build();
        client.set(c);
        unhook = context.host().onShutdown("bacnet-stop", this::stop);
        try {
            c.connect();
        } catch (BACnetTransportException e) {
            throw new CliException(ExitCode.INTERNAL, "the socket cannot be opened: " + Text.oneLine(e.getMessage()));
        }
        context.trace("client on " + describe(network()));
        return c;
    }

    /** The client of the process. The stop runs the stop actions only: the other commands go on with the client. */
    private BACnetClient borrow(SharedClient shared) {
        SharedClient.Lease lease;
        try {
            lease = shared.borrow(nodeBuilder(), listener);
        } catch (BACnetTransportException e) {
            throw new CliException(ExitCode.INTERNAL, "the socket cannot be opened: " + Text.oneLine(e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new CliException(ExitCode.USAGE, "the network settings do not agree: "
                    + Text.oneLine(e.getMessage()));
        }
        node.set(lease.node());
        client.set(lease.client());
        unhook = context.host().onShutdown("bacnet-stop", this::runStopActions);
        return lease.client();
    }

    /**
     * Says that the run uses a device. When several commands share the client, it refuses a device instance that
     * another command uses at another address.
     *
     * @param device the device
     * @param address the address that the user gave, or empty when the network gives it for the instance
     * @param forChange whether the run will change the device: the network is asked for its address again
     * @throws CliException with {@link ExitCode#REFUSED} when another command uses the instance in another way
     */
    public void claim(DeviceIdentifier device, Optional<BACnetAddress> address, boolean forChange) {
        Optional<SharedClient> shared = context.host().sharedClient();
        if (shared.isPresent()) {
            client();
            shared.get().claim(this, device, address, forChange);
        }
    }

    /** The lock to hold while the wildcard device instance names an address in the client. */
    public Lock lookupLock() {
        return context.host().sharedClient().map(SharedClient::lookup).orElseGet(ReentrantLock::new);
    }

    /**
     * The node of the client: opens the client first.
     *
     * @return the node
     * @throws CliException as {@link #client()} does
     */
    public BACnetNode node() {
        client();
        return node.get();
    }

    private static String describe(NetworkSettings s) {
        if (s.secureConnect().isPresent()) {
            return "BACnet/SC hub " + s.secureConnect().get().primaryHub();
        }
        return s.bind().map(InetAddress::getHostAddress).orElse("a link in memory") + " port " + s.port()
                + s.foreignDevice().map(f -> ", foreign device of " + f.bbmd()).orElse("");
    }

    /**
     * How long to wait for one operation: the APDU timeout × (retries + 1), twice, and 10 s for segmented answers.
     *
     * @return the wait
     */
    public Duration operationTimeout() {
        NetworkSettings s = network();
        return s.timeout().multipliedBy(2L * (s.retries() + 1)).plusSeconds(10);
    }

    /**
     * Waits for an operation of the client.
     *
     * @param <T> the result type
     * @param stage the operation
     * @return the result
     * @throws BACnetException the failure of the operation
     * @throws InterruptedException if the thread is interrupted
     */
    public <T> T await(CompletionStage<T> stage) throws BACnetException, InterruptedException {
        return Blocking.await(stage, operationTimeout());
    }

    /**
     * Waits for an operation that collects answers for a window, such as a discovery: the window, then the wait of
     * {@link #operationTimeout()}.
     *
     * @param <T> the result type
     * @param stage the operation
     * @param window how long the operation collects answers
     * @return the result
     * @throws BACnetException the failure of the operation
     * @throws InterruptedException if the thread is interrupted
     */
    public <T> T await(CompletionStage<T> stage, Duration window) throws BACnetException, InterruptedException {
        return Blocking.await(stage, operationTimeout().plus(window));
    }

    private SiteCache loadedCache() {
        if (cache == null) {
            cache = SiteCache.load(dirs.cache(), siteName(), context.host().clock(), context.options().refresh());
        }
        return cache;
    }

    /**
     * The devices in the cache of the site, when names may come from it.
     *
     * @return the devices seen in the last 24 hours; none with {@code --refresh}
     */
    public List<SiteCache.Device> cachedDevices() {
        SiteCache c = loadedCache();
        return c.refreshed() ? List.of() : c.devices();
    }

    /**
     * The object list of a device in the cache of the site, when names may come from it.
     *
     * @param instance the device instance
     * @return the list, or empty if the cache has none or {@code --refresh} is given
     */
    public Optional<SiteCache.ObjectList> cachedObjects(int instance) {
        SiteCache c = loadedCache();
        return c.refreshed() ? Optional.empty() : c.objects(instance);
    }

    /**
     * Keeps the devices of a discovery in the cache, and writes it.
     *
     * @param found the devices
     * @return {@code true} if the cache cut the list at its limit
     */
    public boolean cacheDevices(List<SiteCache.Device> found) {
        boolean cut = loadedCache().putDevices(found);
        saveCache();
        return cut;
    }

    /**
     * Keeps the name of a device, found with Who-Has, in the cache, and writes it.
     *
     * @param instance the device instance
     * @param name the Object_Name of the device
     */
    public void cacheDeviceName(int instance, String name) {
        loadedCache().nameDevice(instance, name);
        saveCache();
    }

    /**
     * Keeps the object list of a device in the cache, and writes it.
     *
     * @param instance the device instance
     * @param entries the objects and their names
     * @return {@code true} if the cache cut the list at its limit
     */
    public boolean cacheObjects(int instance, List<SiteCache.Entry> entries) {
        boolean cut = loadedCache().putObjects(instance, entries);
        saveCache();
        return cut;
    }

    /** Writes the cache, when it was used. A failure is a note, not an error: the cache is only a help. */
    private void saveCache() {
        if (cache == null) {
            return;
        }
        try {
            if (!cache.save()) {
                context.note("note: the cache is over " + (Limits.CACHE_BYTES >> 20) + " MiB and was not written");
            }
        } catch (IOException e) {
            context.note("note: the cache cannot be written: " + SecureFiles.reason(e));
        }
    }

    /** The audit trail, opened at the first call. */
    public AuditTrail audit() {
        if (audit == null) {
            audit = new AuditTrail(dirs.state(), id, context.host().clock());
        }
        return audit;
    }

    /**
     * Runs an action on Ctrl+C or SIGTERM before the client closes, so that the action can still send requests: a
     * checkout relinquishes its commands. Opens the client if it is not open.
     *
     * @param action the action; it must return in a bounded time
     * @return the registration, to remove when the command ends normally
     * @throws CliException as {@link #client()} does
     */
    public Runnable beforeStop(Runnable action) {
        client();
        stopActions.add(action);
        return () -> stopActions.remove(action);
    }

    /** The shutdown hook: the actions of {@link #beforeStop} in order, then {@link #close()}. */
    private void stop() {
        runStopActions();
        close();
    }

    private void runStopActions() {
        for (Runnable a : stopActions) {
            try {
                a.run();
            } catch (RuntimeException e) {
                context.note("warning: a stop action failed: " + Text.oneLine(String.valueOf(e.getMessage())));
            }
        }
    }

    /** Closes the client and its node. Idempotent. */
    @Override
    public void close() {
        unhook.run();
        unhook = () -> { };
        Optional<SharedClient> shared = context.host().sharedClient();
        if (shared.isPresent()) {
            client.set(null);
            node.set(null);
            shared.get().release(this, listener);
            return;
        }
        BACnetClient c = client.getAndSet(null);
        if (c != null) {
            c.close();
        }
        BACnetNode n = node.getAndSet(null);
        if (n != null) {
            n.close();
        }
    }
}
