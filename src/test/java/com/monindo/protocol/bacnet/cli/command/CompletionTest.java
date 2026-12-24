package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CompletionTest {

    @TempDir
    Path dir;

    private static boolean installed(String shell) {
        for (String p : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
            if (Files.isExecutable(Path.of(p, shell))) {
                return true;
            }
        }
        return false;
    }

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(out).isZero();
        return out;
    }

    private static String script(String shell) {
        CliRun r = CliRun.of("completion", shell);
        assertThat(r.code()).as(r.err()).isZero();
        return r.out();
    }

    @Test
    void bashCompletesCommandsOptionsValuesAndCachedNames() throws Exception {
        Assumptions.assumeTrue(installed("bash"), "no bash");
        Path script = Files.writeString(dir.resolve("bacnet.bash"), script("bash"));
        String probe = """
                source ./bacnet.bash
                bacnet() {
                    case "$*" in
                        *"__complete devices") printf '%s\\n' 6001 @Boiler ;;
                        *"__complete objects 6001") printf '%s\\n' analog-input,1 binary-output,1 ;;
                        *"__complete sites") printf '%s\\n' plant lab ;;
                    esac
                }
                try() { COMP_WORDS=("$@"); COMP_CWORD=$(($# - 1)); COMPREPLY=(); _bacnet; echo "$* => ${COMPREPLY[*]}"; }
                try bacnet re
                try bacnet ede ""
                try bacnet --site pl
                try bacnet --output j
                try bacnet read --in
                try bacnet read ""
                try bacnet --site plant read 6001 ""
                try bacnet sim --generator s
                try bacnet site add plant --
                try bacnet write 6001 analog-input,1 5 --priority ""
                """;
        Files.writeString(dir.resolve("probe.bash"), probe);
        String out = run(dir, "bash", "probe.bash");
        assertThat(out.lines().toList()).contains(
                "bacnet re => read recipients reinit relinquish restore",
                "bacnet ede  => check diff export",
                "bacnet --site pl => plant",
                "bacnet --output j => json jsonl",
                "bacnet read --in => --index",
                "bacnet read  => 6001 @Boiler",
                "bacnet --site plant read 6001  => analog-input,1 binary-output,1",
                "bacnet sim --generator s => sine square",
                "bacnet write 6001 analog-input,1 5 --priority  => ");
        assertThat(out).contains("bacnet site add plant -- => --help --default-priority --force --output --site");
        assertThat(script).isRegularFile();
    }

    @Test
    void theOtherShellsGetTheirScripts() throws Exception {
        String zsh = script("zsh");
        assertThat(zsh).startsWith("#compdef bacnet").contains("bashcompinit", "complete -F _bacnet bacnet");
        if (installed("zsh")) {
            run(dir, "zsh", "-n", Files.writeString(dir.resolve("bacnet.zsh"), zsh).toString());
        }
        String fish = script("fish");
        assertThat(fish).contains("complete -c bacnet -n '__fish_use_subcommand' -a 'read'",
                "-l site -r -a '(bacnet __complete sites)'", "-a '(bacnet __complete devices)'");
        if (installed("fish")) {
            run(dir, "fish", "--no-execute", Files.writeString(dir.resolve("bacnet.fish"), fish).toString());
        }
        String ps = script("powershell");
        assertThat(ps).contains("Register-ArgumentCompleter -Native -CommandName bacnet", "'ede' = @('check', 'diff', 'export')");
        if (installed("pwsh")) {
            Path file = Files.writeString(dir.resolve("bacnet.ps1"), ps);
            run(dir, "pwsh", "-NoProfile", "-Command", "$null = [System.Management.Automation.Language.Parser]"
                    + "::ParseFile('" + file + "', [ref]$null, [ref]$e); if ($e) { exit 1 }");
        }
        assertThat(CliRun.of("completion", "tcsh").code()).isEqualTo(2);
    }

    @Test
    void completeReadsOnlyTheCacheAndPrintsOnlySafeTokens() throws Exception {
        try (TestSite site = new TestSite(dir)) {
            site.addDevice(6002, (byte) 2, "$(touch pwned)");
            assertThat(site.run("--bind", "192.0.2.10", "site", "add", "plant").code()).isZero();
            assertThat(site.run("__complete", "sites").out()).isEqualTo("plant\n");
            assertThat(site.run("__complete", "devices").out()).isEmpty();
            assertThat(site.run("discover", "--deep", "--wait", "1s").code()).isZero();
            List<String> devices = site.run("__complete", "devices").out().lines().toList();
            assertThat(devices).contains("6001", "6002").noneMatch(d -> d.contains("$") || d.contains(" "));
            assertThat(site.run("objects", "6001").code()).isZero();
            assertThat(site.run("__complete", "objects", "6001").out().lines().toList())
                    .contains("analog-input,1", "multi-state-value,1");
            assertThat(site.run("__complete", "objects", "@Boiler room").out()).contains("analog-input,1");
            assertThat(site.run("__complete", "objects", "nothing").out()).isEmpty();
            assertThat(site.run("__complete", "other").out()).isEmpty();
            assertThat(site.run("--site", "missing", "__complete", "devices").code()).isZero();
            CliRun describe = site.run("describe");
            assertThat(describe.out()).doesNotContain("__complete");
        }
    }
}
