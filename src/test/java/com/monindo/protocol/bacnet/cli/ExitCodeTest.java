package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.RejectReason;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

/** The exit code of each failure, and what a failure writes on standard error. */
class ExitCodeTest {

    @Test
    void theCodesAreStable() {
        assertThat(Arrays.stream(ExitCode.values()).mapToInt(ExitCode::code))
                .containsExactly(0, 1, 2, 3, 4, 5, 6, 130, 143);
    }

    @Test
    void eachLibraryFailureHasTheCodeOfItsKind() {
        assertThat(ExitCode.of(new BACnetTimeoutException("no answer", 3))).isEqualTo(ExitCode.NO_ANSWER);
        assertThat(ExitCode.of(new BACnetDeviceNotFoundException(DeviceIdentifier.of(1001))))
                .isEqualTo(ExitCode.NO_ANSWER);
        assertThat(ExitCode.of(new BACnetErrorException(
                new BACnetError(ErrorClass.PROPERTY, ErrorCode.UNKNOWN_PROPERTY), 12, null)))
                .isEqualTo(ExitCode.DEVICE_ERROR);
        assertThat(ExitCode.of(new BACnetRejectException(RejectReason.OTHER))).isEqualTo(ExitCode.DEVICE_ERROR);
        assertThat(ExitCode.of(new BACnetAbortException(AbortReason.OTHER, true))).isEqualTo(ExitCode.DEVICE_ERROR);
        assertThat(ExitCode.of(new BACnetProtocolException("bad answer"))).isEqualTo(ExitCode.DEVICE_ERROR);
        assertThat(ExitCode.of(new BACnetTransportException("no socket", null))).isEqualTo(ExitCode.INTERNAL);
        assertThat(ExitCode.of(new BACnetOverloadException("full"))).isEqualTo(ExitCode.INTERNAL);
        assertThat(ExitCode.of(new BACnetClosedException("closed"))).isEqualTo(ExitCode.INTERNAL);
    }

    @Test
    void wrappedFailuresAreUnwrapped() {
        assertThat(ExitCode.of(new CompletionException(new BACnetTimeoutException("t", 1))))
                .isEqualTo(ExitCode.NO_ANSWER);
        assertThat(ExitCode.of(new ExecutionException(new CompletionException(new CliException(ExitCode.REFUSED,
                "read-only"))))).isEqualTo(ExitCode.REFUSED);
        assertThat(ExitCode.of(new CompletionException("no cause", null))).isEqualTo(ExitCode.INTERNAL);
    }

    /** A completion failure whose cause can be set once, to build a cycle. */
    private static final class Loop extends CompletionException {
        private static final long serialVersionUID = 1L;

        Loop(String message) {
            super(message);
        }
    }

    @Test
    void unwrappingIsBounded() {
        CompletionException a = new Loop("a");
        CompletionException b = new CompletionException("b", a);
        a.initCause(b);
        assertThat(ExitCode.unwrap(a)).isIn(a, b);
        assertThat(ExitCode.of(a)).isEqualTo(ExitCode.INTERNAL);
    }

    @Test
    void anythingElseIsAnInternalError() {
        assertThat(ExitCode.of(new IllegalStateException("bug"))).isEqualTo(ExitCode.INTERNAL);
    }

    @Test
    void aKnownFailureWritesOneLine() {
        StringWriter err = new StringWriter();
        CommandLine cl = Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(err), false);
        int code = Failures.execution(new CompletionException(new BACnetTimeoutException("no answer from 1001", 3)),
                cl, null);
        assertThat(code).isEqualTo(3);
        assertThat(err.toString()).isEqualTo("bacnet: no answer from 1001" + System.lineSeparator());
    }

    @Test
    void aRefusalWritesNoHelpHint() {
        StringWriter err = new StringWriter();
        CommandLine cl = Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(err), false);
        assertThat(Failures.execution(new CliException(ExitCode.REFUSED, "read-only"), cl, null)).isEqualTo(5);
        assertThat(err.toString()).isEqualTo("bacnet: read-only" + System.lineSeparator());
    }

    @Test
    void anUnexpectedFailureWritesOneLineWithItsType() {
        StringWriter err = new StringWriter();
        CommandLine cl = Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(err), false);
        assertThat(Failures.execution(new IllegalStateException("boom"), cl, null)).isEqualTo(1);
        assertThat(err.toString()).isEqualTo("bacnet: internal error: java.lang.IllegalStateException: boom. Please "
                + "report it, with the output of 'bacnet version'." + System.lineSeparator());
    }
}
