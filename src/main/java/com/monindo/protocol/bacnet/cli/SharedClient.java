package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.NodeLimits;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * One client for the commands that run at the same time in one process, such as the jobs of the web explorer: only one
 * socket can have the port. A {@link Session} borrows it, and never closes it.
 *
 * <p>The client keeps one address for each device instance, but two devices of a site can have the same instance by
 * mistake. So each session claims the devices that it uses, with the way that it found them. A claim that does not
 * agree with the claim of another session is refused: a request never goes to the device of another command.
 * Thread-safe.
 */
public final class SharedClient implements AutoCloseable {

    /** The most requests that wait for one device: several commands can read it at the same time. */
    static final int MAX_QUEUED_PER_DEVICE = 1024;

    /** How the sessions found a device: at an address that the user gave, or by its instance. */
    private static final class Binding {
        private Optional<BACnetAddress> address;
        private final Set<Session> owners = new HashSet<>();

        private Binding(Optional<BACnetAddress> address) {
            this.address = address;
        }
    }

    private final Lock lookup = new ReentrantLock();
    private final List<Consumer<DiagnosticEvent>> listeners = new CopyOnWriteArrayList<>();
    private final Map<DeviceIdentifier, Binding> bindings = new HashMap<>();
    private BACnetNode node;
    private BACnetClient client;
    private boolean closed;

    /**
     * What a session borrows.
     *
     * @param client the client, connected
     * @param node its node
     */
    record Lease(BACnetClient client, BACnetNode node) {
    }

    /**
     * Gives the client, and opens it at the first call.
     *
     * @param builder the node builder with the network settings; used at the first call only
     * @param listener gets the diagnostic events until {@link #release}
     * @return the client and its node
     * @throws BACnetTransportException if the socket cannot be opened; the next call tries again
     */
    synchronized Lease borrow(BACnetNode.Builder builder, Consumer<DiagnosticEvent> listener)
            throws BACnetTransportException {
        if (closed) {
            throw new CliException(ExitCode.INTERNAL, "the command stops");
        }
        listeners.add(listener);
        if (client == null) {
            BACnetNode n = null;
            BACnetClient c = null;
            boolean open = false;
            try {
                n = builder.limits(NodeLimits.builder().maxQueuedPerDevice(MAX_QUEUED_PER_DEVICE).build())
                        .diagnosticListener(this::event).build();
                c = BACnetClient.builder().node(n).diagnosticListener(this::event).limits(ClientLimits.builder()
                        .maxObjectListSize(Limits.MAX_OBJECTS).build()).build();
                c.connect();
                open = true;
            } finally {
                if (!open) {
                    listeners.remove(listener);
                    closeAll(c, n);
                }
            }
            node = n;
            client = c;
        }
        return new Lease(client, node);
    }

    private void event(DiagnosticEvent e) {
        listeners.forEach(l -> l.accept(e));
    }

    /** The lock of the question "which device is at this address": the client can ask it for one address at a time. */
    Lock lookup() {
        return lookup;
    }

    /**
     * Says that a session uses a device.
     *
     * @param owner the session
     * @param device the device
     * @param address the address that the user gave, or empty when the network gives it for the instance
     * @param fresh whether to ask the network again, also when the client knows an address
     * @throws CliException with {@link ExitCode#REFUSED} when another session uses the same instance in another way
     */
    synchronized void claim(Session owner, DeviceIdentifier device, Optional<BACnetAddress> address, boolean fresh) {
        Binding b = bindings.computeIfAbsent(device, d -> new Binding(address));
        boolean changed = !b.address.equals(address);
        if (changed && b.owners.stream().anyMatch(o -> o != owner)) {
            throw new CliException(ExitCode.REFUSED, "refused: another command that runs uses device "
                    + device.instance() + b.address.map(a -> " at " + a).orElse(" at the address that the network gives")
                    + ". Two devices can have this instance. Wait for its end, or stop it. Nothing was sent.");
        }
        b.address = address;
        b.owners.add(owner);
        if (address.isEmpty() && (changed || fresh) && client != null) {
            client.forgetDevice(device);
        }
    }

    /**
     * Ends the use of a session: its claims and its listener.
     *
     * @param owner the session
     * @param listener the listener of {@link #borrow}
     */
    synchronized void release(Session owner, Consumer<DiagnosticEvent> listener) {
        listeners.remove(listener);
        for (Iterator<Map.Entry<DeviceIdentifier, Binding>> i = bindings.entrySet().iterator(); i.hasNext();) {
            Map.Entry<DeviceIdentifier, Binding> e = i.next();
            Binding b = e.getValue();
            if (b.owners.remove(owner) && b.owners.isEmpty()) {
                if (b.address.isPresent() && client != null) {
                    client.forgetDevice(e.getKey());
                }
                i.remove();
            }
        }
    }

    /**
     * Closes the client when no session uses it, so that the next {@link #borrow} opens one with new settings.
     *
     * @return {@code false} when a session uses the client: nothing is closed
     */
    public synchronized boolean restart() {
        if (!listeners.isEmpty()) {
            return false;
        }
        closeAll(client, node);
        client = null;
        node = null;
        bindings.clear();
        return true;
    }

    /** Closes the client and its node. The next {@link #borrow} is refused. Idempotent. */
    @Override
    public synchronized void close() {
        closed = true;
        closeAll(client, node);
        client = null;
        node = null;
    }

    private static void closeAll(BACnetClient c, BACnetNode n) {
        if (c != null) {
            c.close();
        }
        if (n != null) {
            n.close();
        }
    }
}
