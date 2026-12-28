package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.nettest.TestPorts;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The commands that change the tables of a BBMD, against a small BBMD that accepts the changes. */
class BbmdChangeTest {

    private static final byte[] ONES = {-1, -1, -1, -1};

    @TempDir
    Path dir;
    private TestSite site;
    private DatagramSocket bbmd;
    /** The entries of the broadcast distribution table: address, port and mask, 10 octets. */
    private volatile byte[] table;
    private volatile byte[] deleted;
    private volatile boolean refuse;

    @BeforeEach
    void start() throws Exception {
        site = TestSite.empty(dir).realNetwork();
        bbmd = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        table = ByteBuffer.allocate(10).put(InetAddress.getLoopbackAddress().getAddress())
                .putShort((short) bbmd.getLocalPort()).put(ONES).array();
        Thread.ofPlatform().daemon().name("test-bbmd").start(this::answer);
    }

    @AfterEach
    void stop() {
        bbmd.close();
        site.close();
    }

    private void answer() {
        byte[] buffer = new byte[1500];
        try {
            while (true) {
                DatagramPacket p = new DatagramPacket(buffer, buffer.length);
                bbmd.receive(p);
                byte[] body = Arrays.copyOfRange(buffer, 4, p.getLength());
                byte[] reply = switch (buffer[1]) {
                    case 0x02 -> message(0x03, table);
                    case 0x01 -> {
                        table = refuse ? table : body;
                        yield message(0x00, new byte[] {0, (byte) (refuse ? 0x10 : 0)});
                    }
                    case 0x08 -> {
                        deleted = body;
                        yield message(0x00, new byte[2]);
                    }
                    default -> null;
                };
                if (reply != null) {
                    bbmd.send(new DatagramPacket(reply, reply.length, p.getSocketAddress()));
                }
            }
        } catch (IOException e) {
            // closed
        }
    }

    private static byte[] message(int function, byte[] body) {
        return ByteBuffer.allocate(4 + body.length).put((byte) 0x81).put((byte) function)
                .putShort((short) (4 + body.length)).put(body).array();
    }

    private String at() {
        return "127.0.0.1:" + bbmd.getLocalPort();
    }

    private CliRun run(String... args) {
        List<String> all = new ArrayList<>(List.of("--bind", "127.0.0.1", "--port",
                Integer.toString(TestPorts.udp())));
        all.addAll(List.of(args));
        return site.run(all.toArray(String[]::new));
    }

    @Test
    void anEntryIsAddedAndRemovedAndTheTableIsReplaced() throws Exception {
        CliRun r = run("--yes", "bbmd", "add", at(), "192.0.2.20", "192.0.2.30:47809/255.255.255.0");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(table).hasSize(30);
        assertThat(Arrays.copyOfRange(table, 10, 30)).containsExactly(192, 0, 2, 20, 0xBA, 0xC0, 255, 255, 255, 255,
                192, 0, 2, 30, 0xBA, 0xC1, 255, 255, 255, 0);
        assertThat(r.out()).contains("\"target\": \"" + at() + "\"", "192.0.2.30:47809/255.255.255.0");
        assertThat(run("--yes", "bbmd", "add", at(), "192.0.2.20").err()).contains("already");
        assertThat(run("--yes", "bbmd", "remove", at(), "192.0.2.99").code()).isEqualTo(2);
        assertThat(run("--yes", "bbmd", "remove", at(), "192.0.2.20").code()).isZero();
        assertThat(table).hasSize(20);
        r = run("--yes", "bbmd", "set", at(), "192.0.2.40");
        assertThat(r.code()).isZero();
        assertThat(r.err()).contains("does not hold the BBMD itself");
        assertThat(table).hasSize(10);
        assertThat(run("--yes", "bbmd", "set", at(), "192.0.2.40", "192.0.2.40").code()).isEqualTo(2);
        assertThat(Files.readString(site.state().resolve("audit.jsonl")).lines().toList()).hasSize(3)
                .allMatch(l -> l.contains("\"service\":\"write-broadcast-distribution-table\""));
    }

    @Test
    void aForeignDeviceIsUnregistered() {
        CliRun r = run("--yes", "bbmd", "unregister", at(), "192.0.2.50:47808");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(deleted).containsExactly(192, 0, 2, 50, 0xBA, 0xC0);
    }

    @Test
    void nothingIsWrittenWithoutTheGateAndARefusalIsAFailure() throws Exception {
        byte[] before = table;
        site.answer(false);
        assertThat(run("bbmd", "add", at(), "192.0.2.20").code()).isEqualTo(5);
        assertThat(site.questions()).last().asString().contains("from " + at(), "192.0.2.20:47808");
        assertThat(run("--read-only", "bbmd", "set", at(), "192.0.2.20").code()).isEqualTo(5);
        assertThat(run("--dry-run", "bbmd", "add", at(), "192.0.2.20").code()).isZero();
        assertThat(run("bbmd", "unregister", at(), "192.0.2.50").code()).isEqualTo(5);
        assertThat(table).isEqualTo(before);
        assertThat(deleted).isNull();
        assertThat(site.state().resolve("audit.jsonl")).doesNotExist();
        refuse = true;
        CliRun r = run("--yes", "bbmd", "add", at(), "192.0.2.20");
        assertThat(r.code()).as(r.err()).isNotZero();
        assertThat(Files.readString(site.state().resolve("audit.jsonl"))).doesNotContain("\"result\":\"ok\"");
    }
}
