package com.monindo.protocol.bacnet.cli.sim;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.function.DoubleConsumer;

/**
 * Makes the next present value of each analog input at each step, with one {@link Generator}. The values are test
 * data, not secrets: the walk uses {@link SplittableRandom} with a seed, so two runs with the same seed give the same
 * values.
 *
 * <p>Not thread-safe: add every target, then call {@link #step()} from one thread.
 */
public final class AnalogSteps {

    /** The steps of one cycle: one step is one hundredth of the range. */
    static final int CYCLE = 100;

    private final Generator kind;
    private final SplittableRandom random;
    private final List<Target> targets = new ArrayList<>();
    private final List<Double> series;
    private int position;

    /**
     * Makes a generator without targets.
     *
     * @param kind how the values change
     * @param seed the start of the random sequence of {@link Generator#WALK}
     */
    public AnalogSteps(Generator kind, long seed) {
        this(kind, seed, List.of());
    }

    /**
     * Makes a generator without targets.
     *
     * @param kind how the values change
     * @param seed the start of the random sequence of {@link Generator#WALK}
     * @param series the values of {@link Generator#REPLAY}, finite, at least one with it
     * @throws IllegalArgumentException if {@code kind} is {@link Generator#REPLAY} and the series is empty
     */
    public AnalogSteps(Generator kind, long seed, List<Double> series) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.random = new SplittableRandom(seed);
        this.series = List.copyOf(series);
        if (kind == Generator.REPLAY && this.series.isEmpty()) {
            throw new IllegalArgumentException("replay needs at least one value");
        }
    }

    /**
     * Adds a value to change at each step. The first value is {@code start}, moved into the range.
     *
     * @param min the smallest value
     * @param max the largest value, not smaller than {@code min}
     * @param start the value now
     * @param sink receives each new value; when it throws {@link IllegalArgumentException} or
     *        {@link IllegalStateException}, the target is removed
     * @throws IllegalArgumentException if a bound is not finite or {@code min > max}
     */
    public void add(double min, double max, double start, DoubleConsumer sink) {
        if (!Double.isFinite(min) || !Double.isFinite(max) || min > max) {
            throw new IllegalArgumentException("the range must be finite, with min <= max");
        }
        double first = Double.isFinite(start) ? Math.clamp(start, min, max) : min;
        targets.add(new Target(min, max, first, phase(min, max, first), Objects.requireNonNull(sink, "sink")));
    }

    /** The step of the sine cycle whose value is nearest to the first value, on the rising side. */
    private static int phase(double min, double max, double first) {
        double half = (max - min) / 2;
        if (half == 0) {
            return 0;
        }
        double angle = Math.asin(Math.clamp((first - min - half) / half, -1.0, 1.0));
        return (int) Math.round(angle / (2 * Math.PI) * CYCLE + CYCLE) % CYCLE;
    }

    /**
     * The number of values that change.
     *
     * @return the targets that are still active
     */
    public int size() {
        return targets.size();
    }

    /** Makes the next value of each target, in the order of {@link #add}, and gives it to its sink. */
    public void step() {
        double replayed = series.isEmpty() ? 0 : series.get(position);
        position = series.isEmpty() ? 0 : (position + 1) % series.size();
        Iterator<Target> it = targets.iterator();
        while (it.hasNext()) {
            Target t = it.next();
            t.step = (t.step + 1) % CYCLE;
            double range = t.max - t.min;
            double next = switch (kind) {
                case RAMP -> t.value + range / CYCLE > t.max ? t.min : t.value + range / CYCLE;
                case WALK -> Math.clamp(t.value + random.nextDouble(-1.0, 1.0) * range / CYCLE, t.min, t.max);
                case SINE -> t.min + range / 2 * (1 + Math.sin(2 * Math.PI * t.step / CYCLE));
                case SQUARE -> t.step < CYCLE / 2 ? t.max : t.min;
                case REPLAY -> replayed;
            };
            try {
                t.sink.accept(next);
                t.value = next;
            } catch (IllegalArgumentException | IllegalStateException e) {
                it.remove();
            }
        }
    }

    /** One changing value. */
    private static final class Target {
        private final double min;
        private final double max;
        private final DoubleConsumer sink;
        private double value;
        private int step;

        private Target(double min, double max, double value, int step, DoubleConsumer sink) {
            this.min = min;
            this.max = max;
            this.value = value;
            this.step = step;
            this.sink = sink;
        }
    }
}
