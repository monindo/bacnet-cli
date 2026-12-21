package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.StringWriter;
import org.junit.jupiter.api.Test;

/** The command line as a whole: formats, help, usage errors and exit codes. */
class MainTest {

    private static final String VERSION = BuildInfo.load().cli();

    @Test
    void versionIsATableOnATerminal() {
        CliRun r = CliRun.onTerminal("version");
        assertThat(r.code()).isZero();
        assertThat(r.err()).isEmpty();
        assertThat(r.out()).startsWith("bacnet         " + VERSION + System.lineSeparator())
                .contains("bacnet-common  ", "bacnet-client  ", "bacnet-server  ", "runtime        Java ");
    }

    @Test
    void versionIsJsonWhenNoPersonReads() {
        CliRun r = CliRun.of("version");
        assertThat(r.code()).isZero();
        assertThat(r.out()).startsWith("{\n  \"schema\": \"bacnet-cli/version/1\",\n  \"cli\": \"" + VERSION + "\",")
                .contains("\"bacnet-common\": \"", "\"bacnet-client\": \"", "\"bacnet-server\": \"",
                        "\"runtime\": \"Java ");
    }

    @Test
    void theOutputOptionChoosesTheFormat() {
        assertThat(CliRun.onTerminal("--output", "json", "version").out()).startsWith("{");
        assertThat(CliRun.of("version", "-o", "table").out()).startsWith("bacnet ");
        assertThat(CliRun.of("version", "-o", "JSON").code()).isEqualTo(ExitCode.USAGE.code());
    }

    @Test
    void aFormatThatTheCommandDoesNotHaveIsAUsageError() {
        CliRun r = CliRun.of("version", "--output", "md");
        assertThat(r.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(r.out()).isEmpty();
        assertThat(r.err()).contains("bacnet version has no output md: use table or json",
                "Run 'bacnet version --help'");
    }

    @Test
    void anUnknownOptionIsAUsageErrorWithNothingOnStandardOutput() {
        CliRun r = CliRun.of("--no-such-option");
        assertThat(r.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(r.out()).isEmpty();
        assertThat(r.err()).contains("Unknown option: '--no-such-option'", "Run 'bacnet --help'");
    }

    @Test
    void anUnknownCommandIsAUsageErrorWithASuggestion() {
        CliRun r = CliRun.of("versoin");
        assertThat(r.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(r.err()).contains("versoin", "version");
    }

    @Test
    void aBadOutputValueIsAUsageError() {
        CliRun r = CliRun.of("--output", "xml", "version");
        assertThat(r.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(r.err()).contains("Invalid value for option '--output': expected one of table, json, jsonl, csv, md but was 'xml'");
    }

    @Test
    void noCommandShowsTheUsageOnStandardError() {
        CliRun r = CliRun.of();
        assertThat(r.code()).isEqualTo(ExitCode.USAGE.code());
        assertThat(r.out()).isEmpty();
        assertThat(r.err()).contains("Usage: bacnet", "describe", "version");
    }

    @Test
    void helpAndVersionOptions() {
        CliRun help = CliRun.of("--help");
        assertThat(help.code()).isZero();
        assertThat(help.out()).contains("Usage: bacnet", "describe", "version", "--output");
        CliRun version = CliRun.of("-V");
        assertThat(version.code()).isZero();
        assertThat(version.out()).isEqualTo("bacnet " + VERSION + System.lineSeparator());
        CliRun commandHelp = CliRun.of("version", "--help");
        assertThat(commandHelp.code()).isZero();
        assertThat(commandHelp.out()).contains("Usage: bacnet version", "--help", "--output");
    }

    @Test
    void describeIsJsonAlsoOnATerminal() {
        CliRun r = CliRun.onTerminal("describe");
        assertThat(r.code()).isZero();
        assertThat(r.out()).startsWith("{\n  \"schema\": \"bacnet-cli/describe/1\",\n  \"name\": \"bacnet\",")
                .contains("\"path\": \"bacnet describe\"", "\"path\": \"bacnet version\"",
                        "\"outputSchema\": \"bacnet-cli/version/1\"", "\"name\": \"no-answer\"",
                        "\"names\": [\n        \"-o\",\n        \"--output\"\n      ]", "\"global\": true")
                .endsWith("}" + System.lineSeparator());
        assertThat(CliRun.of("describe", "--output", "md").out()).startsWith("# Command reference\n");
    }

    @Test
    void theContextRefusesNull() {
        StringWriter w = new StringWriter();
        assertThatThrownBy(() -> new Context(w, w, false, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CliException(null, "m")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theRuntimeNamesJavaAndTheSystem() {
        assertThat(BuildInfo.runtime()).startsWith("Java " + Runtime.version())
                .endsWith(System.getProperty("os.name") + " " + System.getProperty("os.arch"));
    }
}
