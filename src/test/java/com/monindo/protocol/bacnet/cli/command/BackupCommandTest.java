package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet backup} and {@code bacnet restore}: the procedures, the backup set, and the failures. */
class BackupCommandTest {

    private static final byte[] BINARY = new byte[700];

    static {
        for (int i = 0; i < BINARY.length; i++) {
            BINARY[i] = (byte) i;
        }
    }

    @TempDir
    Path dir;

    private TestSite site;
    private ScriptedDevice device;

    @BeforeEach
    void start() throws Exception {
        site = new TestSite(dir.resolve("site"));
        device = site.addScripted(6003, (byte) 3).password("s3cret")
                .file(1, "alpha config\n".getBytes(StandardCharsets.UTF_8)).file(2, BINARY);
        site.env("BACNET_DEVICE_PASSWORD", "s3cret");
    }

    @AfterEach
    void stop() {
        site.close();
    }

    @Test
    void aBackupReadsEachFileAndARestoreWritesThemBack() throws Exception {
        Path set = dir.resolve("set");
        CliRun r = site.run("--yes", "backup", "6003", "--dir", set.toString());
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/backup/1").containsEntry("device", 6003L);
        assertThat(Files.readString(set.resolve("file-1.bin"))).isEqualTo("alpha config\n");
        assertThat(Files.readAllBytes(set.resolve("file-2.bin"))).isEqualTo(BINARY);
        Map<String, Object> manifest = JsonReader.readObject(Files.readString(set.resolve("backup.json")));
        assertThat(manifest).containsEntry("schema", "bacnet-backup/1").containsEntry("vendorIdentifier", 999L);
        assertThat(device.received).containsSubsequence("reinit 2 with password", "reinit 3 with password");
        assertThat(device.backupState()).isZero();
        assertThat(r.out() + r.err()).doesNotContain("s3cret");

        device.file(1, "changed\n".getBytes(StandardCharsets.UTF_8));
        device.received.clear();
        CliRun back = site.onTerminal("--yes", "restore", "6003", "--dir", set.toString());
        assertThat(back.code()).as(back.err()).isZero();
        assertThat(back.out()).contains("restore of device 6003", "2 files written, device idle");
        assertThat(new String(device.content(1), StandardCharsets.UTF_8)).isEqualTo("alpha config\n");
        assertThat(device.content(2)).isEqualTo(BINARY);
        assertThat(device.received).containsSubsequence("reinit 4 with password", "reinit 5 with password")
                .doesNotContain("reinit 6 with password");
        CliRun log = site.run("audit", "log", "--last", "20");
        assertThat(log.out()).contains("\"command\": \"backup\"", "\"command\": \"restore\"",
                "\"service\": \"atomic-write-file\"", "\"password\": \"environment\"").doesNotContain("s3cret");
    }

    @Test
    void aDeviceThatIsSilentForLongAfterEndRestoreIsAwaited() throws Exception {
        Path set = dir.resolve("set");
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString()).code()).isZero();
        java.util.concurrent.atomic.AtomicInteger silent = new java.util.concurrent.atomic.AtomicInteger();
        device.onRead(p -> {
            if (device.received.contains("reinit 5 with password") && silent.getAndIncrement() < 5) {
                throw new IllegalStateException("the device restarts"); // the client then stops asking for a time
            }
        });
        CliRun r = site.run("--yes", "restore", "6003", "--dir", set.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(silent.get()).isGreaterThan(5);
        assertThat(JsonReader.readObject(r.out())).containsEntry("state", "idle");
    }

    @Test
    void aDeviceWithOneConfigurationFileIsBackedUpAndRestored() throws Exception {
        // A list of one element comes as that element alone: the bacnet-stack server of the lab does so.
        ScriptedDevice one = site.addScripted(6004, (byte) 4).password("s3cret")
                .file(5, "only file\n".getBytes(StandardCharsets.UTF_8));
        Path set = dir.resolve("one");
        CliRun r = site.run("--yes", "backup", "6004", "--dir", set.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(Files.readString(set.resolve("file-5.bin"))).isEqualTo("only file\n");
        one.file(5, "changed\n".getBytes(StandardCharsets.UTF_8));
        CliRun back = site.run("--yes", "restore", "6004", "--dir", set.toString());
        assertThat(back.code()).as(back.err()).isZero();
        assertThat(new String(one.content(5), StandardCharsets.UTF_8)).isEqualTo("only file\n");
    }

    @Test
    void recordFilesGoThroughBackupRestoreAndFile() throws Exception {
        device.recordFile(3, List.of("r1".getBytes(StandardCharsets.UTF_8), "record two".getBytes(
                StandardCharsets.UTF_8), new byte[] {0, 1, 2}));
        Path set = dir.resolve("set");
        CliRun r = site.run("--yes", "backup", "6003", "--dir", set.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(Files.readString(set.resolve("file-3.records.json"))).contains("\"records\"", "cjE=");
        device.recordFile(3, List.of("other".getBytes(StandardCharsets.UTF_8)));
        CliRun back = site.run("--yes", "restore", "6003", "--dir", set.toString());
        assertThat(back.code()).as(back.err()).isZero();
        assertThat(device.records(3)).hasSize(3);
        assertThat(new String(device.records(3).get(1), StandardCharsets.UTF_8)).isEqualTo("record two");
        Path got = dir.resolve("got.json");
        CliRun get = site.run("file", "get", "6003", "file,3", got.toString());
        assertThat(get.code()).as(get.err()).isZero();
        assertThat(Files.readString(got)).isEqualTo(Files.readString(set.resolve("file-3.records.json")));
        device.recordFile(3, List.of());
        CliRun put = site.run("--yes", "file", "put", "6003", "file,3", got.toString());
        assertThat(put.code()).as(put.err()).isZero();
        assertThat(device.records(3)).hasSize(3);
        Files.writeString(got, "{\"schema\":\"other\"}");
        assertThat(site.run("--yes", "file", "put", "6003", "file,3", got.toString()).code()).isEqualTo(2);
        Files.writeString(got, "{\"schema\":\"bacnet-cli/file-records/1\",\"records\":[1]}");
        assertThat(site.run("--yes", "file", "put", "6003", "file,3", got.toString()).code()).isEqualTo(2);
        Files.writeString(got, "{\"schema\":\"bacnet-cli/file-records/1\",\"records\":[\"%%\"]}");
        assertThat(site.run("--yes", "file", "put", "6003", "file,3", got.toString()).code()).isEqualTo(2);
        Files.writeString(got, "not json");
        assertThat(site.run("--yes", "file", "put", "6003", "file,3", got.toString()).code()).isEqualTo(2);
        assertThat(site.run("file", "get", "6003", "file,3", dir.resolve("small.json").toString(),
                "--max-size", "2").code()).isEqualTo(6);
    }

    @Test
    void aRestoreThatFailsSendsAbortRestore() throws Exception {
        Path set = dir.resolve("set");
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString()).code()).isZero();
        Files.writeString(set.resolve("backup.json"), Files.readString(set.resolve("backup.json"))
                .replace("\"file,2\"", "\"file,7\"").replace("file-2.bin", "file-7.bin"));
        Files.copy(set.resolve("file-2.bin"), set.resolve("file-7.bin"));
        device.received.clear();
        CliRun r = site.run("--yes", "restore", "6003", "--dir", set.toString());
        assertThat(r.code()).isEqualTo(4);
        assertThat(r.err()).contains("file,7 is not in the Configuration_Files of device 6003");
        assertThat(device.received).containsSubsequence("reinit 4 with password", "reinit 6 with password");
        assertThat(device.backupState()).isZero();
    }

    @Test
    void aBackupSetThatChangedIsRefused() throws Exception {
        Path set = dir.resolve("set");
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString()).code()).isZero();
        Files.writeString(set.resolve("file-1.bin"), "tampered\n");
        device.received.clear();
        CliRun r = site.run("--yes", "restore", "6003", "--dir", set.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("has changed since the backup");
        assertThat(device.received).isEmpty();
        Files.writeString(set.resolve("file-1.bin"), "alpha config\n");
        assertThat(site.run("--yes", "restore", "6001", "--dir", set.toString()).err())
                .contains("the backup is of device 6003, not of device 6001");
        for (String bad : List.of("{}", "{\"schema\":\"bacnet-backup/1\",\"device\":6003,\"files\":[]}",
                "{\"schema\":\"bacnet-backup/1\",\"device\":6003,\"files\":[{\"object\":\"file,1\",\"access\":"
                        + "\"stream\",\"file\":\"../x.bin\",\"sha256\":\"" + "0".repeat(64) + "\"}]}")) {
            Files.writeString(set.resolve("backup.json"), bad);
            assertThat(site.run("--yes", "restore", "6003", "--dir", set.toString()).code()).as(bad).isEqualTo(2);
        }
    }

    @Test
    void ctrlCEndsTheBackupOnTheDevice() throws Exception {
        device.slowBackup();
        TestSite.Running run = site.start("--yes", "backup", "6003", "--dir", dir.resolve("set").toString());
        long end = System.nanoTime() + 10_000_000_000L;
        while (device.backupState() != 1 && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        assertThat(device.backupState()).isEqualTo(1);
        run.interrupt();
        CliRun r = run.end();
        assertThat(r.code()).isNotZero();
        assertThat(r.err()).contains("stopped: ending the procedure on the device");
        assertThat(device.received).containsSubsequence("reinit 2 with password", "reinit 3 with password");
        assertThat(device.backupState()).isZero();
        assertThat(Files.exists(dir.resolve("set/backup.json"))).isFalse();
    }

    @Test
    void theGateAndTheOptionsApply() throws Exception {
        Path set = dir.resolve("set");
        CliRun dry = site.onTerminal("--dry-run", "backup", "6003", "--dir", set.toString());
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("dry run, not sent: reinitialize: start-backup on device 6003",
                "read each configuration file", "reinitialize: end-backup");
        assertThat(device.received).isEmpty();
        assertThat(site.run("backup", "6003", "--dir", set.toString()).code()).isEqualTo(5);
        assertThat(site.run("--read-only", "--yes", "backup", "6003", "--dir", set.toString()).code()).isEqualTo(5);
        Files.writeString(set.resolve("other.txt"), "x");
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString()).err()).contains("holds files");
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString(), "--max-size", "0").code())
                .isEqualTo(2);
        assertThat(site.run("--yes", "backup", "6003", "--dir", set.toString(), "--force", "--max-size", "100")
                .code()).isEqualTo(6);
        assertThat(device.received).containsSubsequence("reinit 2 with password", "reinit 3 with password");
        site.env("BACNET_DEVICE_PASSWORD", "wrong");
        device.received.clear();
        CliRun wrong = site.run("--yes", "backup", "6003", "--dir", dir.resolve("other").toString());
        assertThat(wrong.code()).isEqualTo(4);
        assertThat(device.received).contains("reinit 2 with password").doesNotContain("reinit 3 with password");
    }
}
