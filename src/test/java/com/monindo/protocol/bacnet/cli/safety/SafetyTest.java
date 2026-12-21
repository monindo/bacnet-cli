package com.monindo.protocol.bacnet.cli.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.cli.config.Limits;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SafetyTest {

    @TempDir
    Path dir;

    @Test
    void theAuditTrailTurnsAtItsLimit() throws Exception {
        AuditTrail audit = new AuditTrail(dir, "session-1", Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        audit.open();
        audit.open();
        String big = "x".repeat(1 << 20);
        for (int i = 0; i < 12 * (Limits.AUDIT_FILES + 1); i++) {
            audit.record(Map.of("command", "write", "padding", big));
        }
        assertThat(dir.resolve("audit." + Limits.AUDIT_FILES + ".jsonl")).exists();
        assertThat(dir.resolve("audit." + (Limits.AUDIT_FILES + 1) + ".jsonl")).doesNotExist();
        assertThat(Files.size(audit.file())).isLessThanOrEqualTo(Limits.AUDIT_BYTES);
        assertThat(Files.readAllLines(audit.file()).get(0))
                .startsWith("{\"schema\":\"bacnet-cli/audit/1\",\"time\":\"1970-01-01T00:00:00Z\","
                        + "\"session\":\"session-1\"");
    }

    @Test
    void anAuditTrailThatCannotBeWrittenStopsTheCommand() throws Exception {
        Files.writeString(dir.resolve("file"), "x");
        AuditTrail audit = new AuditTrail(dir.resolve("file"), "s", Clock.systemUTC());
        assertThatThrownBy(audit::open).hasMessageContaining("nothing was sent");
    }

    @Test
    void theConfirmationTakesYesOnly() {
        assertThat(Confirmer.yes("yes")).isTrue();
        assertThat(Confirmer.yes(" Y ")).isTrue();
        assertThat(Confirmer.yes("no")).isFalse();
        assertThat(Confirmer.yes("")).isFalse();
        assertThat(Confirmer.yes(null)).isFalse();
        assertThat(Confirmer.terminal().ask("?")).isEmpty();
    }

    @Test
    void aChangeSaysWhatItDoes() {
        ObjectIdentifier ao = new ObjectIdentifier(ObjectType.ANALOG_OUTPUT, 1);
        Change relinquish = new Change(DeviceIdentifier.of(1), Optional.empty(), ao,
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), Optional.of(Priority.of(8)),
                Optional.of(new BACnetValue.Real(1f)), BACnetValue.Null.INSTANCE);
        assertThat(SafetyGate.describe(relinquish)).isEqualTo(
                "relinquish analog-output,1 present-value at priority 8 on device 1, value before: 1");
        Change array = new Change(DeviceIdentifier.of(1), Optional.empty(), ao,
                PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 3), Optional.empty(), Optional.empty(),
                new BACnetValue.Real(2f));
        assertThat(SafetyGate.describe(array)).isEqualTo("write 2 to analog-output,1 priority-array[3] on device 1");
        assertThat(SafetyGate.failure(new BACnetTimeoutException("t", 1))).isEqualTo("timeout");
        assertThat(SafetyGate.failure(new BACnetAbortException(AbortReason.OTHER, false))).isEqualTo("abort");
    }
}
