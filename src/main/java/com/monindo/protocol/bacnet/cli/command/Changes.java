package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.safety.Action;
import com.monindo.protocol.bacnet.cli.safety.Announcement;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.Request;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/** What the commands that change a device share: the priority rule and the output. */
final class Changes {

    private Changes() {
    }

    /**
     * The write priority: {@code --priority}, else the default priority of the site profile.
     *
     * @param context the run
     * @param option the value of {@code --priority}, or {@code null}
     * @return the priority, or empty when neither gives one
     * @throws CliException with {@link ExitCode#USAGE} for a priority outside 1 to 16
     */
    static Optional<Priority> priority(Context context, Integer option) {
        OptionalInt p = option != null ? OptionalInt.of(option) : context.session().defaultPriority();
        if (p.isEmpty()) {
            return Optional.empty();
        }
        if (p.getAsInt() < 1 || p.getAsInt() > 16) {
            throw new CliException(ExitCode.USAGE, "--priority: must be 1 to 16");
        }
        if (p.getAsInt() == 6) {
            context.note("note: priority 6 is for the minimum on and off times of the device");
        }
        return Optional.of(Priority.of(p.getAsInt()));
    }

    /** The address of a device that the client knows. */
    static Optional<BACnetAddress> address(Context context, DeviceIdentifier device) {
        return context.session().client().knownDevice(device).map(DiscoveredDevice::address);
    }

    /**
     * Writes the result of a plan.
     *
     * @param context the run
     * @param format the output format
     * @param schema the schema of the JSON output
     * @param plan the requests
     * @param result what the gate did
     */
    static void write(Context context, OutputFormat format, String schema, List<Change> plan,
            SafetyGate.Result result) {
        boolean dryRun = result == SafetyGate.Result.DRY_RUN;
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (Change c : plan) {
                list.add(json(c));
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", schema);
            doc.put("dryRun", dryRun);
            doc.put("sent", !dryRun);
            doc.put("changes", list);
            context.println(Json.write(doc, true));
            return;
        }
        for (Change c : plan) {
            context.println((dryRun ? "dry run, not sent: " : "sent: ") + SafetyGate.describe(c));
        }
    }

    /**
     * One change in a JSON document.
     *
     * @param c the change
     * @return the fields, in their order; the caller can remove one
     */
    static Map<String, Object> json(Change c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device", c.device().instance());
        m.put("address", c.address().map(SiteCache::address).orElse(null));
        m.put("object", Values.object(c.object()));
        m.put("property", c.property().property().name());
        m.put("index", c.property().arrayIndex().isPresent() ? c.property().arrayIndex().getAsLong() : null);
        m.put("priority", c.priority().map(Priority::level).orElse(null));
        m.put("before", c.before().map(Values::json).orElse(null));
        m.put("value", Values.json(c.value()));
        return m;
    }

    private static Map<String, Object> json(Action a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device", a.device().instance());
        m.put("address", a.address().map(SiteCache::address).orElse(null));
        m.put("service", a.service());
        m.put("object", a.object().map(Values::object).orElse(null));
        m.put("request", a.fields());
        return m;
    }

    private static Map<String, Object> json(Announcement n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device", null);
        m.put("target", n.target());
        m.put("service", n.service());
        m.put("request", n.fields());
        return m;
    }

    /**
     * Writes the result of a plan of actions.
     *
     * @param context the run
     * @param format the output format
     * @param schema the schema of the JSON output
     * @param plan the requests
     * @param result what the gate did
     * @param extra more fields of the JSON document, after {@code changes}; can be empty
     */
    static void writeActions(Context context, OutputFormat format, String schema, List<? extends Request> plan,
            SafetyGate.Result result, Map<String, Object> extra) {
        boolean dryRun = result == SafetyGate.Result.DRY_RUN;
        if (format == OutputFormat.JSON) {
            List<Object> list = new ArrayList<>();
            for (Request r : plan) {
                list.add(switch (r) {
                    case Change c -> json(c);
                    case Action a -> json(a);
                    case Announcement n -> json(n);
                });
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", schema);
            doc.put("dryRun", dryRun);
            doc.put("sent", !dryRun);
            doc.put("changes", list);
            doc.putAll(extra);
            context.println(Json.write(doc, true));
            return;
        }
        for (Request a : plan) {
            context.println((dryRun ? "dry run, not sent: " : "sent: ") + SafetyGate.describe(a));
        }
    }
}
