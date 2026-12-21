package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.cli.resolve.ObjectResolver;
import com.monindo.protocol.bacnet.cli.resolve.PropertyNames;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import com.monindo.protocol.bacnet.cli.safety.Change;
import com.monindo.protocol.bacnet.cli.safety.SafetyGate;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet checkout}: commands points, checks what they do, and relinquishes every command at the end. */
@Command(name = "checkout", description = "Run a point-to-point checkout plan: command each point, wait for the "
        + "expected feedback, read the other points, then relinquish every command that it sent, also after a "
        + "failure and on Ctrl+C. Asks for confirmation once; --dry-run shows the plan and sends nothing. Writes an "
        + "HTML report and a JUnit report on request.")
public final class CheckoutCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/checkout/1";
    /** The most time between two reads of an expectation. */
    static final Duration POLL = Duration.ofSeconds(1);
    /** How long Ctrl+C waits for the reports after the relinquishes, before the process stops. */
    static final Duration REPORT_WAIT = Duration.ofSeconds(10);

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);

    @Parameters(index = "0", paramLabel = "PLAN", description = "The checkout plan, a YAML file.")
    private Path planFile;

    @Option(names = "--report", paramLabel = "FILE", description = "Write an HTML report to this file.")
    private Path report;

    @Option(names = "--junit", paramLabel = "FILE", description = "Write a JUnit XML report to this file.")
    private Path junit;

    @Option(names = "--force", description = "Replace the report files if they exist.")
    private boolean force;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public CheckoutCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return SCHEMA;
    }

    /** A point with its device and objects found. */
    record Resolved(CheckoutPlan.Point point, DeviceIdentifier device, ObjectIdentifier object, PropertyReference ref,
            Optional<Change> change, DeviceIdentifier expectDevice, ObjectIdentifier expectObject,
            PropertyReference expectRef) {
    }

    /**
     * The outcome of one point.
     *
     * @param point the point
     * @param title what the point does, in a few words, escaped
     * @param status {@code pass}, {@code fail}, {@code error} or {@code not-run}
     * @param observed the last value read, if any
     * @param detail why it failed, escaped
     * @param seconds how long the point took
     */
    record Outcome(CheckoutPlan.Point point, String title, String status, Optional<BACnetValue> observed,
            String detail, double seconds) {
    }

    /**
     * One relinquish at the end.
     *
     * @param change the relinquish
     * @param error why it failed, or empty
     */
    record Relinquish(Change change, Optional<String> error) {
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        SafetyGate gate = new SafetyGate(context, "checkout");
        gate.checkAllowed();
        OutputFormat format = context.format("checkout", OUTPUTS);
        if (force && report == null && junit == null) {
            throw new CliException(ExitCode.USAGE, "--force goes with --report or --junit");
        }
        Path path = context.host().directory().resolve(planFile);
        String text;
        try {
            text = SecureFiles.read(path, Limits.MAX_CONFIG_BYTES);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, path + " cannot be read: " + SecureFiles.reason(e));
        }
        CheckoutPlan plan = CheckoutPlan.read(text, path.toString());
        String site = context.session().siteName();
        if (plan.site().isPresent() && context.session().profile().map(p -> !p.name().equals(plan.site().get()))
                .orElse(true)) {
            throw new CliException(ExitCode.USAGE, "the plan is for the site '" + Text.escape(plan.site().get())
                    + "': give --site " + Text.escape(plan.site().get()));
        }
        List<Resolved> resolved = resolve(plan);
        List<Change> commands = resolved.stream().flatMap(r -> r.change().stream()).toList();
        if (gate.confirmPlan(commands) == SafetyGate.Result.DRY_RUN) {
            for (Resolved r : resolved) {
                context.println("dry run, not sent: point " + r.point().index() + ": " + title(r));
            }
            if (!commands.isEmpty()) {
                context.println("dry run: then relinquish the " + commands.size() + " commands");
            }
            return ExitCode.SUCCESS.code();
        }
        List<Change> commanded = new ArrayList<>();
        List<Relinquish> relinquished = new ArrayList<>();
        AtomicBoolean cleaned = new AtomicBoolean();
        CountDownLatch stop = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        // One clean-up, by the thread that comes first; the other thread waits until it is done.
        Runnable cleanUp = () -> {
            synchronized (relinquished) {
                if (cleaned.compareAndSet(false, true)) {
                    relinquishAll(gate, commands, commanded, relinquished);
                }
            }
        };
        Runnable unhook = context.session().beforeStop(() -> {
            synchronized (commanded) {
                stop.countDown();
            }
            context.note("stopped: relinquishing the commands of the checkout");
            cleanUp.run();
            try {
                // Give the command the time to write its reports before the process stops.
                if (!finished.await(REPORT_WAIT.toNanos(), TimeUnit.NANOSECONDS)) {
                    context.note("warning: the reports are not written");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            return runPlan(new Run(gate, format, path, site, commands, commanded, relinquished, stop), resolved,
                    cleanUp, unhook);
        } finally {
            finished.countDown();
        }
    }

    /** The state of a checkout that runs. */
    private record Run(SafetyGate gate, OutputFormat format, Path path, String site, List<Change> commands,
            List<Change> commanded, List<Relinquish> relinquished, CountDownLatch stop) {
    }

    private int runPlan(Run run, List<Resolved> resolved, Runnable cleanUp, Runnable unhook)
            throws InterruptedException {
        SafetyGate gate = run.gate();
        List<Change> commands = run.commands();
        List<Change> commanded = run.commanded();
        List<Relinquish> relinquished = run.relinquished();
        CountDownLatch stop = run.stop();
        Path path = run.path();
        List<Outcome> outcomes = new ArrayList<>();
        Instant started = Instant.now(context.host().clock());
        try {
            for (Resolved r : resolved) {
                if (stop.getCount() == 0) {
                    break;
                }
                outcomes.add(run(gate, commands, r, commanded, stop));
            }
        } finally {
            cleanUp.run();
            unhook.run();
        }
        List<Relinquish> done;
        synchronized (relinquished) {
            done = List.copyOf(relinquished);
        }
        for (int i = outcomes.size(); i < resolved.size(); i++) {
            outcomes.add(new Outcome(resolved.get(i).point(), title(resolved.get(i)), "not-run", Optional.empty(),
                    "the checkout stopped", 0));
        }
        Path name = path.getFileName();
        CheckoutReport result = new CheckoutReport(name == null ? path.toString() : name.toString(), run.site(),
                started, outcomes, done);
        if (report != null) {
            Path f = context.host().directory().resolve(report);
            FileTransfer.writeLocal(f, result.html().getBytes(StandardCharsets.UTF_8), force);
            context.note("wrote " + f);
        }
        if (junit != null) {
            Path f = context.host().directory().resolve(junit);
            FileTransfer.writeLocal(f, result.junit().getBytes(StandardCharsets.UTF_8), force);
            context.note("wrote " + f);
        }
        write(run.format(), result);
        boolean ok = outcomes.stream().allMatch(o -> o.status().equals("pass"))
                && done.stream().allMatch(x -> x.error().isEmpty());
        return ok ? ExitCode.SUCCESS.code() : ExitCode.PARTIAL.code();
    }

    private List<Resolved> resolve(CheckoutPlan plan) throws BACnetException, InterruptedException {
        Devices devices = new Devices(context);
        ObjectResolver objects = new ObjectResolver(context);
        List<Resolved> out = new ArrayList<>();
        for (CheckoutPlan.Point p : plan.points()) {
            try {
                DeviceIdentifier dev = devices.resolve(p.target().device(), p.command(), Optional.empty()).device();
                ObjectIdentifier o = objects.resolve(dev, p.target().object(), p.command());
                PropertyReference ref = PropertyReference.of(PropertyNames.parse(p.target().property()));
                DeviceIdentifier ed = dev;
                ObjectIdentifier eo = o;
                PropertyReference er = ref;
                Optional<CheckoutPlan.Target> et = p.expect().flatMap(CheckoutPlan.Expect::target);
                if (et.isPresent()) {
                    ed = devices.resolve(et.get().device(), false, Optional.empty()).device();
                    eo = objects.resolve(ed, et.get().object(), false);
                    er = PropertyReference.of(PropertyNames.parse(et.get().property()));
                }
                Optional<Change> change = Optional.empty();
                if (p.command()) {
                    List<PropertyResult> now = Reads.batch(context, dev, List.of(Map.entry(o, ref),
                            Reads.ref(o, PropertyIdentifier.STATE_TEXT)));
                    BACnetValue v = ValueParser.parse(o.type(), ref.property(), OptionalLong.empty(),
                            p.value().orElseThrow(), false, texts(now.get(1).value()));
                    change = Optional.of(new Change(dev, Changes.address(context, dev), o, ref,
                            Optional.of(Priority.of(p.priority())), now.get(0).value(), v));
                }
                out.add(new Resolved(p, dev, o, ref, change, ed, eo, er));
            } catch (CliException e) {
                throw new CliException(e.exitCode(), "point " + p.index() + " (" + p.line() + "): " + e.getMessage());
            }
        }
        return out;
    }

    private static List<String> texts(Optional<BACnetValue> v) {
        if (v.isPresent()) {
            return Values.elements(v.get()).stream().map(s -> s instanceof BACnetValue.CharacterString c ? c.text()
                    : Values.plain(s)).toList();
        }
        return List.of();
    }

    private Outcome run(SafetyGate gate, List<Change> plan, Resolved r, List<Change> commanded, CountDownLatch stop)
            throws InterruptedException {
        long t0 = System.nanoTime();
        Session session = context.session();
        String title = title(r);
        if (r.change().isPresent()) {
            Change c = r.change().get();
            try {
                gate.send(c, plan, ch -> {
                    context.trace("WriteProperty " + SafetyGate.describe(ch));
                    // Under the lock: the clean-up after Ctrl+C waits for this write, then relinquishes it.
                    synchronized (commanded) {
                        if (stop.getCount() == 0) {
                            throw new InterruptedException("the checkout stopped");
                        }
                        commanded.add(ch);
                        try {
                            session.await(session.client().writeProperty(ch.device(), ch.object(), ch.property(),
                                    ch.value(), ch.priority().orElseThrow()));
                        } catch (BACnetTimeoutException e) {
                            throw e; // the device can have taken it: relinquish it at the end
                        } catch (BACnetException e) {
                            commanded.remove(commanded.size() - 1); // the device refused it
                            throw e;
                        }
                    }
                });
            } catch (BACnetException e) {
                return new Outcome(r.point(), title, "error", Optional.empty(), "the command failed: "
                        + Failure.text(e), seconds(t0));
            }
        }
        if (r.point().expect().isEmpty()) {
            return new Outcome(r.point(), title, "pass", Optional.empty(), "", seconds(t0));
        }
        CheckoutPlan.Expect e = r.point().expect().get();
        long end = System.nanoTime() + (r.point().command() ? r.point().settle().toNanos() : 0);
        Optional<BACnetValue> last = Optional.empty();
        String why = "";
        while (true) {
            try {
                List<PropertyResult> read = Reads.batch(context, r.expectDevice(), List.of(
                        Map.entry(r.expectObject(), r.expectRef()),
                        Reads.ref(r.expectObject(), PropertyIdentifier.STATE_TEXT)));
                last = read.get(0).value();
                if (last.isEmpty()) {
                    why = "the read failed: " + Reads.errorText(read.get(0).error().orElseThrow());
                } else {
                    Optional<String> miss = check(e, r.expectObject().type(), last.get(), texts(read.get(1).value()));
                    if (miss.isEmpty()) {
                        return new Outcome(r.point(), title, "pass", last, "", seconds(t0));
                    }
                    why = miss.get();
                }
            } catch (BACnetException ex) {
                why = "the read failed: " + Failure.text(ex);
            }
            long left = end - System.nanoTime();
            if (left <= 0 || stop.await(Math.min(left, POLL.toNanos()), TimeUnit.NANOSECONDS)) {
                return new Outcome(r.point(), title, last.isEmpty() ? "error" : "fail", last, why, seconds(t0));
            }
        }
    }

    /**
     * Checks a value against an expectation.
     *
     * @return empty when it matches, else why it does not
     */
    static Optional<String> check(CheckoutPlan.Expect e, ObjectType type, BACnetValue v, List<String> stateTexts) {
        OptionalDoubleValue n = OptionalDoubleValue.of(v);
        if (e.min().isPresent() || e.max().isPresent()) {
            if (n.empty()) {
                return Optional.of("expected a number, read " + Text.oneLine(Values.plain(v)));
            }
            boolean low = e.min().isPresent() && n.value() < e.min().getAsDouble();
            boolean high = e.max().isPresent() && n.value() > e.max().getAsDouble();
            return low || high ? Optional.of("expected " + range(e) + ", read " + Values.plain(v)) : Optional.empty();
        }
        String want = e.value().orElseThrow().strip();
        if (ValueParser.decimal(want) && !n.empty()) {
            double tolerance = e.tolerance().orElse(0);
            return Math.abs(n.value() - Double.parseDouble(want)) <= tolerance + 1e-9 ? Optional.empty()
                    : Optional.of("expected " + want + (tolerance > 0 ? " ± " + fmt(tolerance) : "") + ", read "
                            + Values.plain(v));
        }
        String got = Values.plain(v);
        if (v instanceof BACnetValue.Enumerated en && Values.binary(type)) {
            got = en.value() == 1 ? "active" : en.value() == 0 ? "inactive" : got;
        } else if (v instanceof BACnetValue.Unsigned u && Values.multiState(type) && u.value() >= 1
                && u.value() <= stateTexts.size()) {
            if (Ascii.equalsIgnoreCase(stateTexts.get((int) u.value() - 1), want)) {
                return Optional.empty();
            }
        }
        return Ascii.equalsIgnoreCase(got, want) ? Optional.empty()
                : Optional.of("expected " + Text.oneLine(want) + ", read " + Text.oneLine(got));
    }

    /** A number, if the value is one. */
    record OptionalDoubleValue(boolean empty, double value) {
        static OptionalDoubleValue of(BACnetValue v) {
            return switch (v) {
                case BACnetValue.Real r -> new OptionalDoubleValue(false, r.value());
                case BACnetValue.DoubleValue d -> new OptionalDoubleValue(false, d.value());
                case BACnetValue.Unsigned u -> new OptionalDoubleValue(false, u.value());
                case BACnetValue.Signed s -> new OptionalDoubleValue(false, s.value());
                case BACnetValue.Enumerated en -> new OptionalDoubleValue(false, en.value());
                default -> new OptionalDoubleValue(true, 0);
            };
        }
    }

    private static String range(CheckoutPlan.Expect e) {
        return (e.min().isPresent() ? fmt(e.min().getAsDouble()) : "-inf") + " to "
                + (e.max().isPresent() ? fmt(e.max().getAsDouble()) : "+inf");
    }

    private static String fmt(double d) {
        return Double.isFinite(d) ? BigDecimal.valueOf(d).stripTrailingZeros().toPlainString() : Double.toString(d);
    }

    private static double seconds(long t0) {
        return Math.round((System.nanoTime() - t0) / 1e6) / 1000.0;
    }

    /** The tolerance of an expectation in its text: only for a number, and only when it is not 0. */
    private static String tolerance(CheckoutPlan.Expect e) {
        double t = e.tolerance().orElse(0);
        return t > 0 && e.value().map(String::strip).filter(ValueParser::decimal).isPresent() ? " ± " + fmt(t) : "";
    }

    private static String title(Resolved r) {
        CheckoutPlan.Point p = r.point();
        String target = Values.object(r.object()) + (r.ref().property().equals(PropertyIdentifier.PRESENT_VALUE) ? ""
                : " " + r.ref().property().name()) + " of device " + r.device().instance();
        String what = p.command() ? "command " + target + " = " + Text.oneLine(p.value().orElse("")) + " at priority "
                + p.priority() : "read " + target;
        String expect = p.expect().map(e -> ", expect " + (e.target().isPresent() ? Values.object(r.expectObject())
                + " of device " + r.expectDevice().instance() + " " : "") + e.value().map(Text::oneLine)
                .orElse(range(e)) + tolerance(e)).orElse("");
        return p.name().map(n -> Text.oneLine(n) + ": ").orElse("") + what + expect;
    }

    private void relinquishAll(SafetyGate gate, List<Change> plan, List<Change> commanded,
            List<Relinquish> relinquished) {
        List<Change> sent;
        synchronized (commanded) {
            sent = new ArrayList<>(commanded);
        }
        Session session = context.session();
        for (int i = sent.size() - 1; i >= 0; i--) {
            Change c = sent.get(i);
            Change back = new Change(c.device(), c.address(), c.object(), c.property(), c.priority(),
                    Optional.of(c.value()), BACnetValue.Null.INSTANCE);
            Optional<String> error = Optional.empty();
            try {
                gate.send(back, plan, ch -> {
                    context.trace("WriteProperty " + SafetyGate.describe(ch));
                    session.await(session.client().writeProperty(ch.device(), ch.object(), ch.property(),
                            ch.value(), ch.priority().orElseThrow()));
                });
            } catch (BACnetException e) {
                error = Optional.of(Failure.text(e));
                context.note("warning: " + SafetyGate.describe(back) + " failed: " + Failure.text(e));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                error = Optional.of("interrupted");
            } catch (CliException e) {
                error = Optional.of(e.getMessage());
                context.note("warning: " + e.getMessage());
            }
            relinquished.add(new Relinquish(back, error));
        }
    }

    private void write(OutputFormat format, CheckoutReport r) {
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("plan", r.plan());
            doc.put("site", r.site());
            doc.put("started", r.started().toString());
            doc.put("passed", r.count("pass"));
            doc.put("failed", r.count("fail"));
            doc.put("errors", r.count("error"));
            doc.put("notRun", r.count("not-run"));
            List<Object> points = new ArrayList<>();
            for (Outcome o : r.outcomes()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("point", o.point().index());
                m.put("title", o.title());
                m.put("status", o.status());
                m.put("observed", o.observed().map(Values::json).orElse(null));
                m.put("detail", o.detail().isEmpty() ? null : o.detail());
                m.put("seconds", o.seconds());
                points.add(m);
            }
            doc.put("points", points);
            List<Object> rel = new ArrayList<>();
            for (Relinquish x : r.relinquished()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("device", x.change().device().instance());
                m.put("object", Values.object(x.change().object()));
                m.put("priority", x.change().priority().map(Priority::level).orElse(null));
                m.put("error", x.error().orElse(null));
                rel.add(m);
            }
            doc.put("relinquished", rel);
            context.println(Json.write(doc, true));
            return;
        }
        Table t = new Table("POINT", "STATUS", "SECONDS", "WHAT", "DETAIL");
        for (Outcome o : r.outcomes()) {
            t.row(o.point().index(), o.status(), o.seconds(), o.title(), o.detail());
        }
        context.print(t.render());
        long failed = r.relinquished().stream().filter(x -> x.error().isPresent()).count();
        context.println(r.count("pass") + " passed, " + r.count("fail") + " failed, " + r.count("error")
                + " errors, " + r.count("not-run") + " not run; " + (r.relinquished().size() - failed)
                + " commands relinquished" + (failed > 0 ? ", " + failed + " relinquishes failed" : ""));
    }
}
