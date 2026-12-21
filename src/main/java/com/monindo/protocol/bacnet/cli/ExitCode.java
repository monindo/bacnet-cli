package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** The exit codes of the CLI. They are stable: a script can test them. */
public enum ExitCode {
    /** The command did what it was asked. */
    SUCCESS(0, "success"),
    /** A fault of the CLI or of the host: a bug, a socket that cannot open, a file that cannot be written. */
    INTERNAL(1, "internal error"),
    /** The command line is wrong. */
    USAGE(2, "usage error: unknown option, bad value, options that do not go together"),
    /** The device did not answer. */
    NO_ANSWER(3, "no answer: device not found, timeout"),
    /** The device answered, with a failure. */
    DEVICE_ERROR(4, "the device answered with an Error, Reject or Abort"),
    /** A safety rule stopped the command before it sent anything. */
    REFUSED(5, "refused by a safety rule: read-only, not confirmed, not allowed by the profile"),
    /** Some points failed; the output has the others. */
    PARTIAL(6, "partial result: some points failed, the others are in the output"),
    /** Ctrl+C. The Java runtime gives this code. */
    INTERRUPTED(130, "stopped by SIGINT (Ctrl+C)"),
    /** A termination request. The Java runtime gives this code. */
    TERMINATED(143, "stopped by SIGTERM");

    private static final int MAX_CAUSES = 16;

    private final int code;
    private final String meaning;

    ExitCode(int code, String meaning) {
        this.code = code;
        this.meaning = meaning;
    }

    /** The number that the process returns. */
    public int code() {
        return code;
    }

    /** What the code means, in one line. */
    public String meaning() {
        return meaning;
    }

    /**
     * The exit code of a failure. A {@link CliException} gives its own code; each library exception gives the code of
     * its kind; anything else is an internal error.
     *
     * @param failure the failure, possibly wrapped in a {@link CompletionException} or an {@link ExecutionException}
     * @return the exit code
     */
    public static ExitCode of(Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof CliException e) {
            return e.exitCode();
        }
        if (cause instanceof BACnetException e) {
            return switch (e) {
                case BACnetTimeoutException t -> NO_ANSWER;
                case BACnetDeviceNotFoundException n -> NO_ANSWER;
                case BACnetErrorException r -> DEVICE_ERROR;
                case BACnetRejectException r -> DEVICE_ERROR;
                case BACnetAbortException a -> DEVICE_ERROR;
                case BACnetProtocolException p -> DEVICE_ERROR;
                case BACnetTransportException t -> INTERNAL;
                case BACnetOverloadException o -> INTERNAL;
                case BACnetClosedException c -> INTERNAL;
            };
        }
        return INTERNAL;
    }

    /** The cause in a {@link CompletionException} or an {@link ExecutionException}, to a bounded depth. */
    static Throwable unwrap(Throwable failure) {
        Throwable t = failure;
        for (int i = 0; i < MAX_CAUSES && (t instanceof CompletionException || t instanceof ExecutionException)
                && t.getCause() != null; i++) {
            t = t.getCause();
        }
        return t;
    }
}
