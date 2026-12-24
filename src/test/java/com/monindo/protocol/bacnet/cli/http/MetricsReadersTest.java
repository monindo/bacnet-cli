package com.monindo.protocol.bacnet.cli.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.config.IpNetwork;
import com.monindo.protocol.bacnet.cli.config.Limits;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which clients may read the metrics. No client of another host is available on loopback, so this asks the rule. */
class MetricsReadersTest {

    private static final String OPTION = "--metrics-allow-from";

    private static boolean allows(List<String> list, String client) throws UnknownHostException {
        return MetricsEndpoint.allows(IpNetwork.option(list, OPTION), InetAddress.getByName(client));
    }

    @Test
    void onlyThisComputerAndTheListMayRead() throws UnknownHostException {
        assertThat(allows(List.of(), "127.0.0.1")).isTrue();
        assertThat(allows(List.of(), "::1")).isTrue();
        assertThat(allows(List.of(), "192.0.2.7")).isFalse();
        assertThat(allows(List.of("192.0.2.0/24"), "192.0.2.7")).isTrue();
        assertThat(allows(List.of("192.0.2.0/24"), "192.0.3.7")).isFalse();
        assertThat(allows(List.of("192.0.2.7"), "192.0.2.7")).isTrue();
        assertThat(allows(List.of("192.0.2.7"), "192.0.2.8")).isFalse();
        assertThat(allows(List.of("2001:db8::/32"), "2001:db8:1::5")).isTrue();
        assertThat(allows(List.of("0.0.0.0/0"), "2001:db8:1::5")).isFalse();
        assertThat(allows(List.of("0.0.0.0/0"), "198.51.100.1")).isTrue();
    }

    @Test
    void anotherTextIsAUsageError() {
        for (String wrong : List.of("supervisor", "192.0.2.0/33", "192.0.2.0/", "192.0.2.0/-1", "2001:db8::/129")) {
            assertThatThrownBy(() -> IpNetwork.option(List.of(wrong), OPTION)).as(wrong)
                    .isInstanceOf(CliException.class).hasMessageContaining(OPTION);
        }
        List<String> many = Collections.nCopies(Limits.MAX_METRICS_READERS + 1, "192.0.2.1");
        assertThatThrownBy(() -> IpNetwork.option(many, OPTION)).isInstanceOf(CliException.class);
    }
}
