package com.monindo.protocol.bacnet.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.node.BACnetNode;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The claims of the sessions that share a client: a request never goes to the device of another command. */
class SharedClientTest {

    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(6001);
    private static final Optional<BACnetAddress> A = Optional.of(BACnetAddress.ip(
            new InetSocketAddress("192.0.2.30", 47808)));
    private static final Optional<BACnetAddress> B = Optional.of(BACnetAddress.ip(
            new InetSocketAddress("192.0.2.31", 47808)));

    @TempDir
    Path dir;

    private Session session() {
        Host host = Host.of(Map.of("BACNET_CONFIG_DIR", dir.toString(), "BACNET_STATE_DIR", dir.toString()), dir,
                "Linux", q -> Optional.empty(), Network.udp(), Clock.systemUTC());
        return new Context(new StringWriter(), new StringWriter(), false, new RootCommand(), host).session();
    }

    @Test
    void twoCommandsUseADeviceInTheSameWayOnly() {
        try (SharedClient shared = new SharedClient()) {
            Session one = session();
            Session two = session();
            shared.claim(one, DEVICE, A, false);
            shared.claim(two, DEVICE, A, false);
            for (Optional<BACnetAddress> other : java.util.List.of(B, Optional.<BACnetAddress>empty())) {
                assertThatThrownBy(() -> shared.claim(two, DEVICE, other, true)).isInstanceOfSatisfying(
                        CliException.class, e -> {
                            assertThat(e.getMessage()).contains("device 6001", "192.0.2.30", "Nothing was sent");
                            assertThat(e.exitCode()).isEqualTo(ExitCode.REFUSED);
                        });
            }
            shared.release(one, e -> { });
            shared.claim(two, DEVICE, B, false);
            assertThatThrownBy(() -> shared.claim(one, DEVICE, A, false)).isInstanceOf(CliException.class);
            shared.release(two, e -> { });
            shared.claim(one, DEVICE, Optional.empty(), true);
            assertThatThrownBy(() -> shared.claim(two, DEVICE, A, false)).hasMessageContaining(
                    "at the address that the network gives");
        }
    }

    @Test
    void theClientOpensOnceAndNotAfterTheClose() throws Exception {
        InMemoryNetwork network = new InMemoryNetwork();
        SharedClient shared = new SharedClient();
        BACnetNode.Builder builder = BACnetNode.builder().dataLink(network.link(new byte[] {9}));
        SharedClient.Lease first = shared.borrow(builder, e -> { });
        assertThat(shared.borrow(builder, e -> { }).client()).isSameAs(first.client());
        shared.claim(session(), DEVICE, Optional.empty(), true);
        shared.close();
        shared.close();
        assertThatThrownBy(() -> shared.borrow(builder, e -> { })).isInstanceOf(CliException.class);
    }
}
