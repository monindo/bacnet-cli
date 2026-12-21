package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Durations;
import com.monindo.protocol.bacnet.cli.config.Yaml;
import com.monindo.protocol.bacnet.cli.resolve.ValueParser;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * A checkout plan: the points to command or read, and what to expect of each. Immutable.
 *
 * @param site the site of the plan, if it names one
 * @param priority the default priority of the commands, 1 to 16
 * @param settle the default wait after a command, before the expectation fails
 * @param tolerance the default tolerance of a numeric expectation, 0 or more; each expectation with a value and
 *        without its own tolerance has it
 * @param points the points, in order
 */
record CheckoutPlan(Optional<String> site, int priority, Duration settle, double tolerance, List<Point> points) {

    /** The most points of a plan. */
    static final int MAX_POINTS = 10_000;
    /** The longest wait after a command. */
    static final Duration MAX_SETTLE = Duration.ofHours(1);
    /** The default wait after a command. */
    static final Duration SETTLE = Duration.ofSeconds(10);

    /**
     * One reference to a property of an object of a device, as the plan gives it.
     *
     * @param device the device, as the user wrote it
     * @param object the object, as the user wrote it
     * @param property the property, as the user wrote it; default present-value
     */
    record Target(String device, String object, String property) {
    }

    /**
     * What a point expects.
     *
     * @param target where to read, if not the target of the point
     * @param value the expected value, as text
     * @param min the smallest value
     * @param max the largest value
     * @param tolerance the tolerance of a numeric value
     */
    record Expect(Optional<Target> target, Optional<String> value, OptionalDouble min, OptionalDouble max,
            OptionalDouble tolerance) {
    }

    /**
     * One point.
     *
     * @param index the number of the point, from 1
     * @param name the name of the point, if the plan gives one
     * @param command whether the point commands a value; else it reads
     * @param target the commanded or read property
     * @param value the commanded value, as text
     * @param priority the priority of the command
     * @param settle the wait after the command
     * @param expect the expectation, if any
     * @param line where the point is in the file
     */
    record Point(int index, Optional<String> name, boolean command, Target target, Optional<String> value,
            int priority, Duration settle, Optional<Expect> expect, String line) {
    }

    /**
     * Reads a plan.
     *
     * @param text the YAML text
     * @param file the file, for the messages
     * @return the plan
     * @throws CliException with {@link ExitCode#USAGE} for a key or value that is not valid
     */
    static CheckoutPlan read(String text, String file) {
        Yaml.YamlMap m = Yaml.readMap(text, file);
        Optional<String> site = m.text("site");
        int priority = 8;
        Duration settle = SETTLE;
        double tolerance = 0;
        Optional<Yaml.YamlMap> defaults = m.map("defaults");
        if (defaults.isPresent()) {
            Yaml.YamlMap d = defaults.get();
            priority = d.integer("priority", 1, 16).orElse(priority);
            settle = duration(d, "settle").orElse(settle);
            tolerance = number(d, "tolerance").orElse(tolerance);
            if (tolerance < 0) {
                throw d.error("tolerance: must be 0 or more");
            }
            d.noOtherKeys();
        }
        List<Yaml.YamlValue> list = m.list("points");
        m.noOtherKeys();
        if (list.isEmpty() || list.size() > MAX_POINTS) {
            throw m.error("points: 1 to " + MAX_POINTS + " points");
        }
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            points.add(point(i + 1, list.get(i).map(), priority, settle, tolerance));
        }
        return new CheckoutPlan(site, priority, settle, tolerance, points);
    }

    private static Point point(int index, Yaml.YamlMap p, int priority, Duration settle, double tolerance) {
        boolean command = p.has("command");
        if (command == p.has("read")) {
            throw p.error("a point has command or read, not both");
        }
        Yaml.YamlMap t = p.map(command ? "command" : "read").orElseThrow(() -> p.error((command ? "command"
                : "read") + ": expected a mapping"));
        Target target = target(t);
        Optional<String> value = t.text("value");
        int prio = t.integer("priority", 1, 16).orElse(priority);
        if (command && value.isEmpty()) {
            throw t.error("command: value is missing");
        }
        if (!command && (value.isPresent() || t.has("priority"))) {
            throw t.error("read: takes device, object and property only");
        }
        t.noOtherKeys();
        Optional<Expect> expect = p.map("expect").map(e -> expect(e, tolerance));
        if (!command && expect.isEmpty()) {
            throw p.error("a read point needs expect");
        }
        Duration wait = duration(p, "settle").orElse(settle);
        if (!command && p.has("settle")) {
            throw p.error("settle goes with command");
        }
        Optional<String> name = p.text("name");
        p.noOtherKeys();
        return new Point(index, name, command, target, value, prio, wait, expect, p.where());
    }

    private static Target target(Yaml.YamlMap t) {
        for (String k : t.keys()) {
            if (!k.isEmpty() && k.chars().allMatch(c -> c >= '0' && c <= '9')) {
                throw t.error("inside { } a comma separates the keys: write the object as analog-output:1, or put "
                        + "it in quotes (\"analog-output,1\")");
            }
        }
        String device = t.text("device").orElseThrow(() -> t.error("device is missing"));
        String object = t.text("object").orElseThrow(() -> t.error("object is missing"));
        return new Target(device, object, t.text("property").orElse("present-value"));
    }

    private static Expect expect(Yaml.YamlMap e, double defaultTolerance) {
        Optional<Target> target = Optional.empty();
        if (e.has("device") || e.has("object")) {
            target = Optional.of(target(e));
        } else if (e.has("property")) {
            throw e.error("expect: property goes with device and object");
        }
        Optional<String> value = e.text("value");
        OptionalDouble min = number(e, "min");
        OptionalDouble max = number(e, "max");
        OptionalDouble tolerance = number(e, "tolerance");
        if (value.isPresent() == (min.isPresent() || max.isPresent())) {
            throw e.error("expect: value, or min and max");
        }
        if (min.isPresent() && max.isPresent() && min.getAsDouble() > max.getAsDouble()) {
            throw e.error("expect: min is more than max");
        }
        if (tolerance.isPresent() && (tolerance.getAsDouble() < 0 || value.isEmpty())) {
            throw e.error("expect: tolerance is 0 or more, with value");
        }
        e.noOtherKeys();
        if (tolerance.isEmpty() && value.isPresent() && defaultTolerance > 0) {
            tolerance = OptionalDouble.of(defaultTolerance);
        }
        return new Expect(target, value, min, max, tolerance);
    }

    private static Optional<Duration> duration(Yaml.YamlMap m, String key) {
        Optional<Yaml.YamlValue> v = m.value(key);
        if (v.isEmpty()) {
            return Optional.empty();
        }
        Optional<Duration> d = Durations.parse(v.get().text());
        if (d.isEmpty() || d.get().isNegative() || d.get().compareTo(MAX_SETTLE) > 0) {
            throw v.get().error(key + ": a duration from 0s to 1h, such as 20s");
        }
        return d;
    }

    private static OptionalDouble number(Yaml.YamlMap m, String key) {
        Optional<Yaml.YamlValue> v = m.value(key);
        if (v.isEmpty()) {
            return OptionalDouble.empty();
        }
        String t = v.get().text().strip();
        if (!ValueParser.decimal(t)) {
            throw v.get().error(key + ": expected a number");
        }
        double d = Double.parseDouble(t);
        if (!Double.isFinite(d)) {
            throw v.get().error(key + ": expected a finite number");
        }
        return OptionalDouble.of(d);
    }
}
