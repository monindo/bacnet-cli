package com.monindo.protocol.bacnet.cli.sim;

/** How {@code sim --generator} changes the present value of each analog input, at each period. */
public enum Generator {

    /** Up by one hundredth of the range at each step; back to the minimum after the maximum. */
    RAMP,
    /** A random step of at most one hundredth of the range, up or down, kept in the range. */
    WALK,
    /** A sine wave over the range, one cycle in 100 steps. */
    SINE,
    /** The maximum for 50 steps, then the minimum for 50 steps. */
    SQUARE,
    /** The values of a file written by {@code bacnet trend --output csv}, one at each step, then again. */
    REPLAY;

    /** The name of the generator on the command line: {@code ramp}, {@code walk}, {@code sine}, {@code square}. */
    @Override
    public String toString() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
