package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The devices of a command that takes devices or {@code --all}. */
final class Targets {

    private Targets() {
    }

    /**
     * The devices to work on: the devices given, or every device that answers a discovery.
     *
     * @param context the run
     * @param devices the devices given
     * @param all whether {@code --all} is given
     * @param wait the wait of the discovery, or {@code null} for the default
     * @param command the name of the command, for the messages
     * @return the devices, without duplicates, at most {@value Limits#DEVICES}
     * @throws CliException with {@link ExitCode#USAGE} when neither or both are given
     */
    static List<DeviceIdentifier> of(Context context, List<String> devices, boolean all, Duration wait,
            String command) throws BACnetException, InterruptedException {
        AlarmsCommand.requireTargets(devices, all, command);
        if (!all) {
            Set<DeviceIdentifier> out = new LinkedHashSet<>();
            Devices names = new Devices(context);
            for (String d : devices) {
                out.add(names.resolve(d, false, Optional.empty()).device());
            }
            return new ArrayList<>(out);
        }
        return discover(context, wait);
    }

    /** Every device that answers a discovery, by instance, at most {@value Limits#DEVICES}. */
    static List<DeviceIdentifier> discover(Context context, Duration wait) throws BACnetException,
            InterruptedException {
        Duration window = wait == null ? Limits.DISCOVER_WAIT : wait;
        if (!Durations.within(window, Limits.MIN_DISCOVER_WAIT, Limits.MAX_DISCOVER_WAIT)) {
            throw new CliException(ExitCode.USAGE, "--wait: must be 1s to 60s");
        }
        Session session = context.session();
        context.note("Who-Is, waiting " + Durations.format(window) + " for the answers");
        List<DiscoveredDevice> found = new ArrayList<>(session.await(session.client().discover(window), window));
        found.sort((a, b) -> Integer.compare(a.device().instance(), b.device().instance()));
        if (found.size() > Limits.DEVICES) {
            context.note("note: " + found.size() + " devices answered; the first " + Limits.DEVICES + " are used");
            found = found.subList(0, Limits.DEVICES);
        }
        List<DeviceIdentifier> out = new ArrayList<>();
        for (DiscoveredDevice d : found) {
            out.add(d.device());
        }
        return out;
    }
}
