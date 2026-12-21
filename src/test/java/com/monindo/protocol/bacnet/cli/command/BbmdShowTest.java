package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.Main;
import com.monindo.protocol.bacnet.cli.Network;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet bbmd show} against a BBMD of the library, on loopback UDP. */
class BbmdShowTest {

    @TempDir
    Path dir;

    private static int freePort() throws Exception {
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private CliRun run(boolean terminal, String... args) {
        Map<String, String> env = Map.of("BACNET_CONFIG_DIR", dir.resolve("config").toString(), "BACNET_STATE_DIR",
                dir.resolve("state").toString(), "BACNET_CACHE_DIR", dir.resolve("cache").toString());
        Host host = Host.of(env, dir.resolve("home"), "Linux", q -> Optional.empty(), Network.udp(),
                Clock.systemUTC());
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(args, new PrintWriter(out, true), new PrintWriter(err, true), terminal, host);
        return new CliRun(code, out.toString(), err.toString());
    }

    @Test
    void theTablesOfABbmdAreShown() throws Exception {
        InetAddress lo = InetAddress.getByName("127.0.0.1");
        int port = freePort();
        InetSocketAddress own = new InetSocketAddress(lo, port);
        BbmdSettings bbmd = BbmdSettings.builder().entry(BroadcastDistributionEntry.unicast(own))
                .entry(BroadcastDistributionEntry.unicast(new InetSocketAddress("192.0.2.20", 47808)))
                .acceptForeignDevices(4).build();
        try (BACnetNode node = BACnetNode.builder().bindAddress(lo).port(port).device(7100, "BBMD")
                .vendor(999, "Example vendor").bbmd(bbmd).build()) {
            node.start();
            String[] common = {"--bind", "127.0.0.1", "--port", Integer.toString(freePort()), "--timeout", "1s",
                "--retries", "0"};
            CliRun r = run(false, concat(common, "bbmd", "show", "127.0.0.1:" + port));
            assertThat(r.code()).as(r.err()).isZero();
            Map<String, Object> doc = JsonReader.readObject(r.out());
            assertThat(doc).containsEntry("schema", "bacnet-cli/bbmd-show/1");
            assertThat(r.out()).contains("192.0.2.20:47808", "127.0.0.1:" + port);
            CliRun table = run(true, concat(common, "bbmd", "show", "127.0.0.1:" + port));
            assertThat(table.code()).as(table.err()).isZero();
            assertThat(table.out()).contains("192.0.2.20:47808");
            CliRun none = run(false, concat(common, "bbmd", "show", "127.0.0.1:" + freePort()));
            assertThat(none.code()).isNotZero();
        }
    }

    private static String[] concat(String[] a, String... b) {
        String[] all = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }
}
