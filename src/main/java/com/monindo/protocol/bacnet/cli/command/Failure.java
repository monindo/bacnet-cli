package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.cli.ExitCode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The failure of one request, as text and as JSON, for the commands that report a failure and go on. */
final class Failure {

    private Failure() {
    }

    /** The kind of a failure: {@code timeout}, {@code error}, {@code reject}, {@code abort}, … */
    static String kind(BACnetException e) {
        return e.getClass().getSimpleName().replace("BACnet", "").replace("Exception", "").toLowerCase(Locale.ROOT);
    }

    /** A failure as text: {@code property:unknown-property}, {@code reject:unrecognized-service}, {@code timeout}. */
    static String text(BACnetException e) {
        return switch (e) {
            case BACnetErrorException err -> Reads.errorText(err.error());
            case BACnetRejectException r -> "reject:" + r.reason().name();
            case BACnetAbortException a -> "abort:" + a.reason().name();
            default -> kind(e);
        };
    }

    /** A failure as JSON: its kind, and the class and code of an error or the reason of a reject or an abort. */
    static Map<String, Object> json(BACnetException e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind(e));
        switch (e) {
            case BACnetErrorException err -> {
                m.put("class", err.error().errorClass().name());
                m.put("code", err.error().errorCode().name());
            }
            case BACnetRejectException r -> m.put("reason", r.reason().name());
            case BACnetAbortException a -> m.put("reason", a.reason().name());
            default -> {
                // the kind says it all
            }
        }
        return m;
    }

    /**
     * Whether the device does not execute the service: a Reject unrecognized-service, or an Error
     * services:service-request-denied or an optional function that it does not support.
     */
    static boolean unsupported(BACnetException e) {
        if (e instanceof BACnetRejectException r) {
            return r.reason().equals(RejectReason.UNRECOGNIZED_SERVICE);
        }
        if (e instanceof BACnetErrorException err) {
            return err.error().errorClass().equals(ErrorClass.SERVICES)
                    && (err.error().errorCode().equals(ErrorCode.SERVICE_REQUEST_DENIED)
                    || err.error().errorCode().equals(ErrorCode.OPTIONAL_FUNCTIONALITY_NOT_SUPPORTED));
        }
        return false;
    }

    /** The exit code of a run where some items failed: 6 when others succeeded, else the code of the first one. */
    static int exit(int succeeded, BACnetException first) {
        return exit(succeeded, first == null ? null : ExitCode.of(first));
    }

    /** The exit code of a run where some items failed: 6 when others succeeded, else the code of the first one. */
    static int exit(int succeeded, ExitCode first) {
        if (first == null) {
            return ExitCode.SUCCESS.code();
        }
        return succeeded > 0 ? ExitCode.PARTIAL.code() : first.code();
    }
}
