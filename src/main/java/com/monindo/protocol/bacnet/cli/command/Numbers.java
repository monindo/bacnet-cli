package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;

/** Whole numbers of the command line, in a range. */
final class Numbers {

    private Numbers() {
    }

    /**
     * Reads a whole number.
     *
     * @param text the text
     * @param what what the number is, for the message
     * @param min the lowest value, 0 or more
     * @param max the highest value
     * @return the number
     * @throws CliException with {@link ExitCode#USAGE} if the text is not a number of the range
     */
    static long of(String text, String what, long min, long max) {
        if (text.matches("[0-9]{1,10}")) {
            long n = Long.parseLong(text);
            if (n >= min && n <= max) {
                return n;
            }
        }
        throw new CliException(ExitCode.USAGE, what + ": must be " + min + " to " + max);
    }

    /** Checks the number of an option. */
    static void check(Long value, String what, long min, long max) {
        if (value != null && (value < min || value > max)) {
            throw new CliException(ExitCode.USAGE, what + ": must be " + min + " to " + max);
        }
    }
}
