package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AsciiTest {

    @Test
    void onlyAsciiLettersChangeCase() {
        assertThat(Ascii.lower("Present_VALUE")).isEqualTo("present_value");
        assertThat(Ascii.lower("abc")).isSameAs("abc");
        assertThat(Ascii.lower("ÉTÉ İ K")).isEqualTo("ÉtÉ İ k");
        assertThat(Ascii.equalsIgnoreCase("Auto", "aUTO")).isTrue();
        assertThat(Ascii.equalsIgnoreCase("été", "ÉTÉ")).isFalse();
        assertThat(Ascii.equalsIgnoreCase("k", "\u212a")).isFalse();
        assertThat(Ascii.equalsIgnoreCase("ab", "abc")).isFalse();
    }
}
