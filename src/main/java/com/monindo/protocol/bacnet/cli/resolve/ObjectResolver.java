package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Finds the objects of a device: by identifier, or by Object_Name from the cache, else by a Who-Has. A command that
 * changes a device asks the network, not the cache.
 */
public final class ObjectResolver {

    private final Context context;

    /**
     * The resolver of one run.
     *
     * @param context the run
     */
    public ObjectResolver(Context context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    /**
     * Finds an object of a device.
     *
     * @param device the device
     * @param text what the user wrote
     * @param forChange whether the command will change the object: the cache is not used
     * @return the object
     * @throws CliException with {@link ExitCode#USAGE} for a text that is not an object or a name that matches two
     *         objects, with {@link ExitCode#NO_ANSWER} when the device has no object with the name
     * @throws BACnetException the failure of the Who-Has
     * @throws InterruptedException if the thread is interrupted
     */
    public ObjectIdentifier resolve(DeviceIdentifier device, String text, boolean forChange)
            throws BACnetException, InterruptedException {
        ObjectNames.ObjectRef ref = ObjectNames.parse(text);
        if (ref instanceof ObjectNames.ObjectRef.Id id) {
            return id.id();
        }
        String name = ((ObjectNames.ObjectRef.Name) ref).name();
        Session session = context.session();
        if (!forChange) {
            Optional<SiteCache.ObjectList> list = session.cachedObjects(device.instance());
            if (list.isPresent()) {
                List<ObjectIdentifier> found = list.get().entries().stream()
                        .filter(e -> e.name().filter(name::equals).isPresent()).map(SiteCache.Entry::object).toList();
                if (found.size() == 1) {
                    return found.get(0);
                }
                if (found.size() > 1) {
                    throw ambiguous(name, found);
                }
            }
        }
        context.trace("Who-Has " + Text.oneLine(name));
        List<ObjectLocation> answers = session.await(session.client().whoHas(name, Limits.DISCOVER_WAIT),
                Limits.DISCOVER_WAIT);
        TreeSet<String> labels = new TreeSet<>();
        ObjectIdentifier match = null;
        for (ObjectLocation l : answers) {
            if (l.device().equals(device) && name.equals(l.objectName())) {
                match = l.object();
                labels.add(Values.object(l.object()));
            }
        }
        if (match == null) {
            throw new CliException(ExitCode.NO_ANSWER, "device " + device.instance() + " has no object named '"
                    + Text.escape(name) + "': run 'bacnet objects " + device.instance() + "' to see its objects");
        }
        if (labels.size() > 1) {
            throw new CliException(ExitCode.USAGE, "the name '" + Text.escape(name) + "' matches " + labels.size()
                    + " objects of device " + device.instance() + ": " + labels + ". Give the object identifier");
        }
        return match;
    }

    private static CliException ambiguous(String name, List<ObjectIdentifier> found) {
        return new CliException(ExitCode.USAGE, "the name '" + Text.escape(name) + "' matches " + found.size()
                + " objects: " + found.stream().limit(32).map(Values::object).toList()
                + ". Give the object identifier");
    }
}
