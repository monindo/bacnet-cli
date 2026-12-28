package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The gate of the agents: the changes that an agent may send, from the {@code mcp.writable} list of the site profile.
 * An agent may only write or relinquish the Present_Value of a listed object, at a listed priority. Every other
 * change, and every other command that changes a device, is refused. Immutable.
 */
public final class AgentGate {

    /** The commands that an agent may run through the gate. */
    public static final Set<String> COMMANDS = Set.of("write", "relinquish");

    /**
     * One object that an agent may write.
     *
     * @param device the device instance
     * @param object the object
     * @param priorities the write priorities, 1 to 16; empty for an object without a priority array, which an agent
     *        writes without a priority
     */
    public record Grant(int device, ObjectIdentifier object, Set<Integer> priorities) {

        /** Copies the set. */
        public Grant {
            Objects.requireNonNull(object, "object");
            priorities = Set.copyOf(priorities);
        }

        /**
         * The entry on one line, such as {@code device 1001 analog-value,10 at priorities 8, 9}, or
         * {@code device 1001 analog-value,11 without a priority}.
         */
        public String describe() {
            String what = "device " + device + " " + Values.object(object);
            if (priorities.isEmpty()) {
                return what + " without a priority";
            }
            return what + " at priorit"
                    + (priorities.size() == 1 ? "y " : "ies ") + String.join(", ",
                    new TreeSet<>(priorities).stream().map(String::valueOf).toList());
        }
    }

    private final String profile;
    private final List<Grant> grants;

    private AgentGate(String profile, List<Grant> grants) {
        this.profile = profile;
        this.grants = List.copyOf(grants);
    }

    /**
     * Reads the {@code mcp.writable} list of a profile.
     *
     * @param profile the site profile
     * @return the gate; it has no grant when the list is empty
     * @throws CliException with {@link ExitCode#USAGE} for an entry whose device is not an instance or an alias of
     *         one, or whose object is not an identifier
     */
    public static AgentGate of(SiteProfile profile) {
        List<Grant> grants = new ArrayList<>();
        for (SiteProfile.WriteGrant w : profile.agentWrites()) {
            String d = w.device().strip();
            String value = profile.deviceAliases().getOrDefault(d, d);
            if (!value.matches("[0-9]{1,7}") || Integer.parseInt(value) >= ObjectIdentifier.WILDCARD_INSTANCE) {
                throw new CliException(ExitCode.USAGE, w.where() + ": mcp.writable: the device '" + Text.escape(d)
                        + "' is not an instance, nor a device alias of an instance. An address or a device name "
                        + "can change: give the instance");
            }
            ObjectIdentifier object;
            if (ObjectNames.parse(w.object()) instanceof ObjectNames.ObjectRef.Id id) {
                object = id.id();
            } else {
                throw new CliException(ExitCode.USAGE, w.where() + ": mcp.writable: the object '"
                        + Text.escape(w.object()) + "' is not an identifier. A name can change: give av:10 or "
                        + "analog-value,10");
            }
            grants.add(new Grant(Integer.parseInt(value), object, Set.copyOf(w.priorities())));
        }
        return new AgentGate(profile.name(), grants);
    }

    /** The grants, in the order of the profile. */
    public List<Grant> grants() {
        return grants;
    }

    /** The name of the site profile. */
    public String profile() {
        return profile;
    }

    /**
     * Checks one request of a plan.
     *
     * @param r the request
     * @return the reason of the refusal, or empty when an agent may send the request
     */
    public Optional<String> refusal(Request r) {
        if (!(r instanceof Change c)) {
            return Optional.of("an agent can only write and relinquish values");
        }
        if (!c.property().property().equals(PropertyIdentifier.PRESENT_VALUE)
                || c.property().arrayIndex().isPresent()) {
            return Optional.of("an agent can only write the present-value");
        }
        List<Grant> object = grants.stream().filter(g -> g.device() == c.device().instance()
                && g.object().equals(c.object())).toList();
        if (object.isEmpty()) {
            return Optional.of("device " + c.device().instance() + " " + Values.object(c.object())
                    + " is not in its mcp.writable list");
        }
        if (c.priority().isEmpty()) {
            return object.stream().anyMatch(g -> g.priorities().isEmpty()) ? Optional.empty()
                    : Optional.of("the request has no priority: give one of its mcp.writable list");
        }
        if (object.stream().allMatch(g -> g.priorities().isEmpty())) {
            return Optional.of("its mcp.writable list has no priorities for this object: write it without a priority");
        }
        int level = c.priority().map(Priority::level).orElseThrow();
        if (object.stream().noneMatch(g -> g.priorities().contains(level))) {
            return Optional.of("priority " + level + " is not in its mcp.writable list for device "
                    + c.device().instance() + " " + Values.object(c.object()));
        }
        return Optional.empty();
    }
}
