package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.SiteCache;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The safety rules of a command that changes a device, in this order: the read-only lock, the plan with the values
 * before, the gate of the agents (only for a host of an agent: {@link AgentGate}), the dry run, the confirmation, the
 * send, and one line in the audit trail for each request. A request is a write of a property ({@link Change}) or
 * another service ({@link Action}, {@link Announcement}). Not thread-safe.
 */
public final class SafetyGate {

    /**
     * How the requests of a plan are sent.
     *
     * @param <R> the kind of request
     */
    @FunctionalInterface
    public interface Sender<R extends Request> {
        /**
         * Sends one request.
         *
         * @param request the request
         * @throws BACnetException the failure of the request
         * @throws InterruptedException if the thread is interrupted
         */
        void send(R request) throws BACnetException, InterruptedException;
    }

    /** What happened to a plan. */
    public enum Result {
        /** Each request was sent, and the device accepted it. */
        SENT,
        /** {@code --dry-run}: nothing was sent. */
        DRY_RUN
    }

    private final Context context;
    private final String command;
    /** What the devices accepted, for the message when the audit trail fails; a stop action can send too. */
    private final List<String> sent = new CopyOnWriteArrayList<>();

    /**
     * The gate of one command.
     *
     * @param context the run
     * @param command the command name, for the audit trail: {@code write}, {@code relinquish}
     */
    public SafetyGate(Context context, String command) {
        this.context = Objects.requireNonNull(context, "context");
        this.command = Objects.requireNonNull(command, "command");
    }

    /**
     * The first rule: the read-only lock; for a host of an agent, also the commands that an agent may run. Call it
     * before any request, also before the reads of the plan.
     *
     * @throws CliException with {@link ExitCode#REFUSED} when a rule refuses the change
     */
    public void checkAllowed() {
        Optional<String> lock = context.session().readOnlyReason();
        if (lock.isPresent()) {
            throw new CliException(ExitCode.REFUSED, "refused: read-only, because " + lock.get()
                    + ". Nothing was sent.");
        }
        if (context.host().agent().isPresent() && !AgentGate.COMMANDS.contains(command)) {
            throw new CliException(ExitCode.REFUSED, "refused: an agent cannot run '" + command + "'. Nothing was "
                    + "sent.");
        }
    }

    /**
     * The gate of the agents, for a host of an agent: each request must be in the {@code mcp.writable} list of the
     * site profile, read again for each command, so that an edit of the profile applies to the next call.
     *
     * @param plan the requests
     * @throws CliException with {@link ExitCode#REFUSED} for the first request that the list does not allow
     */
    private void checkAgent(List<? extends Request> plan) {
        if (context.host().agent().isEmpty()) {
            return;
        }
        Optional<SiteProfile> profile = context.session().profile();
        if (profile.isEmpty()) {
            throw new CliException(ExitCode.REFUSED, "refused: an agent writes only with a site profile that lists "
                    + "what it may write (mcp.writable). Nothing was sent.");
        }
        AgentGate agents;
        try {
            agents = AgentGate.of(profile.get());
        } catch (CliException e) {
            throw new CliException(ExitCode.REFUSED, "refused: " + e.getMessage() + ". Nothing was sent.");
        }
        for (Request r : plan) {
            Optional<String> no = agents.refusal(r);
            if (no.isPresent()) {
                throw new CliException(ExitCode.REFUSED, "refused: the site profile '" + agents.profile()
                        + "' does not let an agent " + describe(r) + ": " + no.get() + ". Nothing was sent.");
            }
        }
    }

    /**
     * Applies the dry run, the confirmation, the send and the audit trail to a plan.
     *
     * @param <R> the kind of request
     * @param plan the requests, in the order to send them
     * @param sender how to send one request
     * @return {@link Result#DRY_RUN} with {@code --dry-run}, else {@link Result#SENT}
     * @throws CliException with {@link ExitCode#REFUSED} when the change is not confirmed, with {@link ExitCode#INTERNAL}
     *         when the audit trail cannot be written
     * @throws BACnetException the failure of a request; the requests after it are not sent
     * @throws InterruptedException if the thread is interrupted
     */
    public <R extends Request> Result apply(List<R> plan, Sender<R> sender) throws BACnetException,
            InterruptedException {
        if (confirmPlan(plan) == Result.DRY_RUN) {
            return Result.DRY_RUN;
        }
        for (R c : plan) {
            send(c, sender);
        }
        return Result.SENT;
    }

    /**
     * Applies the rules before the first request of a plan: the locks, the dry run, the confirmation, and opens the
     * audit trail. For a command that sends its requests one by one with {@link #send}, such as a checkout.
     *
     * @param plan the requests that the command can send, in order; the confirmation shows them
     * @return {@link Result#DRY_RUN} with {@code --dry-run}: send nothing; else {@link Result#SENT}: send them
     * @throws CliException with {@link ExitCode#REFUSED} when the change is not confirmed, with {@link ExitCode#INTERNAL}
     *         when the audit trail cannot be opened
     */
    public Result confirmPlan(List<? extends Request> plan) {
        checkAllowed();
        checkAgent(plan);
        if (context.options().dryRun()) {
            return Result.DRY_RUN;
        }
        confirm(plan);
        context.session().audit().open();
        return Result.SENT;
    }

    /**
     * Sends one request of a confirmed plan, or one that takes a request of the plan back, and writes its audit line.
     *
     * @param <R> the kind of request
     * @param request the request
     * @param sender how to send it
     * @throws CliException with {@link ExitCode#INTERNAL} when the audit trail cannot be written
     * @throws BACnetException the failure of the request; its audit line is written
     * @throws InterruptedException if the thread is interrupted
     */
    public <R extends Request> void send(R request, Sender<R> sender) throws BACnetException, InterruptedException {
        AuditTrail audit = context.session().audit();
        try {
            sender.send(request);
        } catch (BACnetException e) {
            record(audit, request, failure(e));
            throw e;
        } catch (InterruptedException e) {
            record(audit, request, "interrupted"); // the device can have taken it
            throw e;
        }
        sent.add(describe(request));
        record(audit, request, "ok");
    }

    private void confirm(List<? extends Request> plan) {
        boolean agent = context.host().requester().isPresent();
        if (context.options().yes() && !agent) {
            return;
        }
        String question = (plan.size() == 1 ? describe(plan.get(0))
                : plan.size() + " changes, the first: " + describe(plan.get(0))) + ". Send?";
        Optional<Boolean> answer = context.host().confirmer().confirm(plan, question);
        if (answer.isEmpty() && agent) {
            throw new CliException(ExitCode.REFUSED, "refused: nobody confirmed the change. Nothing was sent.");
        }
        if (answer.isEmpty()) {
            throw new CliException(ExitCode.REFUSED, "refused: no terminal can confirm the change. Give --yes to "
                    + "confirm it, or --dry-run to see it. Nothing was sent.");
        }
        if (!answer.get()) {
            throw new CliException(ExitCode.REFUSED, "not confirmed. Nothing was sent.");
        }
    }

    /**
     * One line that says what a request does, for the confirmation and the notes.
     *
     * @param r the request
     * @return the line, with the text of the device escaped
     */
    public static String describe(Request r) {
        return switch (r) {
            case Action a -> Text.oneLine(a.summary() + " on device " + a.device().instance()
                    + a.address().map(x -> " (" + x + ")").orElse(""));
            case Announcement n -> Text.oneLine(n.summary());
            case Change c -> describe(c);
        };
    }

    /**
     * A request as data, for a program that shows a plan: what it does, on which device, and the values before and
     * after. Two requests with the same data do the same.
     *
     * @param r the request
     * @return the fields, in order, for {@code Json}
     */
    public static Map<String, Object> data(Request r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", describe(r));
        m.put("address", r.address().map(SiteCache::address).orElse(null));
        switch (r) {
            case Change c -> {
                m.put("device", c.device().instance());
                m.put("target", target(c));
                m.put("priority", c.priority().map(Priority::level).orElse(null));
                m.put("before", c.before().map(Values::json).orElse(null));
                m.put("after", Values.json(c.value()));
            }
            case Action a -> {
                m.put("device", a.device().instance());
                m.put("target", a.object().map(Values::object).orElse(null));
                m.put("service", a.service());
                m.put("fields", a.fields());
            }
            case Announcement n -> {
                m.put("device", null);
                m.put("target", n.target());
                m.put("service", n.service());
                m.put("fields", n.fields());
            }
        }
        return m;
    }

    private static String describe(Change c) {
        String what = c.value() instanceof BACnetValue.Null && c.priority().isPresent()
                ? "relinquish " + target(c) + " at priority " + c.priority().get().level()
                : "write " + Values.plain(c.value()) + " to " + target(c)
                        + c.priority().map(p -> " at priority " + p.level()).orElse("");
        return Text.oneLine(what + " on device " + c.device().instance()
                + c.address().map(a -> " (" + a + ")").orElse("")
                + c.before().map(b -> ", value before: " + Values.plain(b)).orElse(""));
    }

    private static String target(Change c) {
        return Values.object(c.object()) + " " + c.property().property().name()
                + (c.property().arrayIndex().isPresent() ? "[" + c.property().arrayIndex().getAsLong() + "]" : "");
    }

    private void record(AuditTrail audit, Request r, String result) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("via", context.host().requester().orElse("cli"));
        line.put("command", command);
        line.put("site", context.session().profile().map(p -> (Object) p.name()).orElse(null));
        line.put("device", switch (r) {
            case Change c -> (Object) c.device().instance();
            case Action a -> (Object) a.device().instance();
            case Announcement n -> null;
        });
        line.put("address", r.address().map(SiteCache::address).orElse(null));
        if (r instanceof Change c) {
            line.put("object", Values.object(c.object()));
            line.put("property", c.property().property().name());
            line.put("index", c.property().arrayIndex().isPresent() ? c.property().arrayIndex().getAsLong() : null);
            line.put("priority", c.priority().map(Priority::level).orElse(null));
            line.put("before", c.before().map(Values::json).orElse(null));
            line.put("sent", Values.json(c.value()));
        } else {
            line.put("object", r instanceof Action a ? a.object().map(Values::object).orElse(null) : null);
            line.put("property", null);
            line.put("index", null);
            line.put("priority", null);
            line.put("before", null);
            line.put("sent", null);
            line.put("service", r instanceof Action a ? a.service() : ((Announcement) r).service());
            line.put("request", r instanceof Action a ? a.fields() : ((Announcement) r).fields());
            if (r instanceof Announcement n) {
                line.put("target", n.target());
            }
        }
        line.put("result", result);
        try {
            audit.record(line);
        } catch (IOException e) {
            throw new CliException(ExitCode.INTERNAL, "the audit trail " + audit.file() + " cannot be written: "
                    + Text.oneLine(e.getMessage()) + ". Sent before the stop: "
                    + (sent.isEmpty() ? "nothing" : String.join("; ", sent)) + ".");
        }
    }

    /** The {@code result} field of a request that failed: the error class and code, or {@code timeout}. */
    static String failure(BACnetException e) {
        if (e instanceof BACnetTimeoutException) {
            return "timeout";
        }
        if (e instanceof BACnetErrorException err) {
            return err.error().errorClass().name() + ":" + err.error().errorCode().name();
        }
        return e.getClass().getSimpleName().replace("BACnet", "").replace("Exception", "").toLowerCase(Locale.ROOT);
    }
}
