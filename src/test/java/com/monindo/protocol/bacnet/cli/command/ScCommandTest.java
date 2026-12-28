package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.sc.TestCertificates;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code bacnet sc cert} and {@code bacnet sc hub}: test certificates, and a hub that a node of the CLI reaches. */
class ScCommandTest {

    @TempDir
    Path dir;

    private TestSite site;
    private Path certs;

    @BeforeEach
    void start() throws Exception {
        site = TestSite.empty(dir.resolve("site")).realNetwork();
        certs = dir.resolve("certs");
    }

    @AfterEach
    void stop() {
        site.close();
    }

    private static X509Certificate certificate(Path file) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(Files.readAllBytes(file)));
    }

    @Test
    void certMakesACaAndCertificatesThatItSigns() throws Exception {
        CliRun r = site.run("--output", "json", "sc", "cert", certs.toString(), "hub=127.0.0.1,hub.example",
                "node-1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.err()).contains("never use them on a site network");
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("schema", "bacnet-cli/sc-cert/1");
        assertThat((List<?>) doc.get("certificates")).hasSize(3);

        X509Certificate ca = certificate(certs.resolve("ca.pem"));
        X509Certificate hub = certificate(certs.resolve("hub.pem"));
        X509Certificate node = certificate(certs.resolve("node-1.pem"));
        assertThat(ca.getBasicConstraints()).isZero();
        assertThat(ca.getKeyUsage()[5]).as("keyCertSign").isTrue();
        assertThat(ca.getSubjectX500Principal().getName()).isEqualTo("CN=bacnet test CA");
        ca.verify(ca.getPublicKey());
        for (X509Certificate c : List.of(hub, node)) {
            c.verify(ca.getPublicKey());
            c.checkValidity();
            assertThat(c.getVersion()).isEqualTo(3);
            assertThat(c.getSigAlgName()).isEqualTo("SHA256withECDSA");
            assertThat(c.getBasicConstraints()).isEqualTo(-1);
            assertThat(c.getKeyUsage()[0]).as("digitalSignature").isTrue();
            assertThat(c.getExtendedKeyUsage()).containsExactly("1.3.6.1.5.5.7.3.1", "1.3.6.1.5.5.7.3.2");
            assertThat(c.getIssuerX500Principal()).isEqualTo(ca.getSubjectX500Principal());
            assertThat(c.getNotAfter().toInstant()).isBetween(Instant.now().plus(Duration.ofDays(29)),
                    Instant.now().plus(Duration.ofDays(31)));
        }
        assertThat(hub.getSubjectAlternativeNames()).containsExactlyInAnyOrder(List.of(2, "hub"),
                List.of(2, "hub.example"), List.of(7, "127.0.0.1"));
        assertThat(node.getSubjectAlternativeNames()).containsExactly(List.of(2, "node-1"));

        String key = Files.readString(certs.resolve("hub-key.pem"));
        assertThat(key).startsWith("-----BEGIN PRIVATE KEY-----"); // gitleaks:allow
        byte[] der = Base64.getMimeDecoder().decode(key.replaceAll("-----[A-Z ]+-----", ""));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der)));
        s.update(new byte[] {1, 2, 3});
        byte[] sig = s.sign();
        s.initVerify(hub.getPublicKey());
        s.update(new byte[] {1, 2, 3});
        assertThat(s.verify(sig)).as("the key belongs to the certificate").isTrue();
        if (certs.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            for (String f : List.of("ca-key.pem", "hub-key.pem", "node-1-key.pem")) {
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(certs.resolve(f))))
                        .isEqualTo("rw-------");
            }
        }
    }

    @Test
    void certReusesTheCaAndNeverOverwritesAFile() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "hub").code()).isZero();
        String before = Files.readString(certs.resolve("hub-key.pem"));
        CliRun r = site.run("sc", "cert", certs.toString(), "node-2", "hub");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("hub.pem exists already");
        assertThat(certs.resolve("node-2.pem")).doesNotExist();
        assertThat(Files.readString(certs.resolve("hub-key.pem"))).isEqualTo(before);

        r = site.run("--output", "table", "sc", "cert", certs.toString(), "node-2", "--days", "7");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).containsPattern("ca .* no").containsPattern("node-2 .* yes");
        X509Certificate ca = certificate(certs.resolve("ca.pem"));
        certificate(certs.resolve("node-2.pem")).verify(ca.getPublicKey());

        Files.delete(certs.resolve("ca-key.pem"));
        assertThat(site.run("sc", "cert", certs.toString(), "node-3").err()).contains("only one of ca.pem");
        assertThat(site.run("sc", "cert", certs.toString(), "ca").err()).contains("is 'ca'");
        assertThat(site.run("sc", "cert", dir.resolve("x").toString(), "a", "--days", "0").err())
                .contains("--days: must be 1 to 825");
        assertThat(site.run("sc", "cert", dir.resolve("x").toString(), "a=no_such name").err())
                .contains("is not an IP address or a DNS name");
        assertThat(site.run("sc", "cert", dir.resolve("x").toString(), "../a").err()).contains("is not a name");
        assertThat(dir.resolve("x")).doesNotExist();
    }

    @Test
    void aCaFromOtherToolsWithASec1KeySignsToo() throws Exception {
        TestCertificates.Issued ca = TestCertificates.ca("other CA", Instant.now().minusSeconds(60),
                Instant.now().plus(Duration.ofDays(2)));
        byte[] pkcs8 = ca.key().getEncoded();
        byte[] sec1 = Arrays.copyOfRange(pkcs8, pkcs8.length - sec1Length(pkcs8), pkcs8.length);
        Files.createDirectories(certs);
        Files.writeString(certs.resolve("ca.pem"), TestCertificates.pem(ca.certificate()));
        Files.writeString(certs.resolve("ca-key.pem"), "-----BEGIN EC PRIVATE KEY-----\n" // gitleaks:allow
                + Base64.getMimeEncoder().encodeToString(sec1) + "\n-----END EC PRIVATE KEY-----\n");
        CliRun r = site.run("sc", "cert", certs.toString(), "node");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.err()).contains("the certificates end with the CA");
        certificate(certs.resolve("node.pem")).verify(ca.certificate().getPublicKey());

        TestCertificates.Issued other = TestCertificates.ca("third CA", Instant.now(), Instant.now().plusSeconds(60));
        Files.writeString(certs.resolve("ca-key.pem"), TestCertificates.pem(other.key()));
        r = site.run("sc", "cert", certs.toString(), "node-x");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("the key does not belong to the certificate");
    }

    /** The length of the last element of a PKCS#8 key, the OCTET STRING with the SEC 1 key, without its header. */
    private static int sec1Length(byte[] pkcs8) {
        // From the start: a random key can hold the same three octets as the header.
        for (int i = 0; i < pkcs8.length - 2; i++) {
            if (pkcs8[i] == 0x04 && (pkcs8[i + 1] & 0xff) == pkcs8.length - i - 2 && pkcs8[i + 2] == 0x30) {
                return pkcs8.length - i - 2;
            }
        }
        throw new AssertionError("no SEC 1 key in the PKCS#8 key");
    }

    @Test
    void aNodeOfTheCliReadsTheDeviceOfTheHub() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "hub=127.0.0.1", "client").code()).isZero();
        TestSite.Running hub = site.start("--verbose", "--output", "jsonl", "sc", "hub", "--listen", "127.0.0.1:0",
                certs.resolve("hub.pem").toString(), certs.resolve("hub-key.pem").toString(), "--ca",
                certs.resolve("ca.pem").toString(), "--device", "4100", "--name", "Lab hub", "--duration", "60s");
        if (!hub.waitFor("\"event\":\"started\"")) {
            CliRun failed = hub.end();
            throw new AssertionError("the hub did not start: exit " + failed.code() + ": " + failed.err());
        }
        Matcher m = Pattern.compile("wss://127\\.0\\.0\\.1:([0-9]+)").matcher(hub.out().toString());
        assertThat(m.find()).isTrue();
        Path profile = dir.resolve("client.yaml");
        Files.writeString(profile, "hubs: [wss://127.0.0.1:" + m.group(1) + "]\n"
                + "certificate: " + certs.resolve("client.pem") + "\n"
                + "key: { file: " + certs.resolve("client-key.pem") + " }\n"
                + "ca: [" + certs.resolve("ca.pem") + "]\n"
                + "device-uuid: " + UUID.randomUUID() + "\n");
        CliRun read = site.runWithoutTimeouts("--sc-profile", profile.toString(), "--output", "json", "read", "4100",
                "device,4100", "object-name", "model-name");
        assertThat(read.code()).as(read.err()).isZero();
        assertThat(read.out()).contains("Lab hub", "bacnet sc hub");
        hub.interrupt();
        assertThat(hub.out().toString()).as("the stop hook returns after the last event, as the process ends then")
                .contains("\"event\":\"stopped\"");
        CliRun end = hub.end();
        assertThat(end.code()).as(end.err()).isZero();
        assertThat(end.err()).contains("sc hub: listening on wss://127.0.0.1:", "For a test network only")
                .as("the events of the libraries come through the CLI, not through their default log")
                .contains("> event STATE_CHANGED: server NEW -> RUNNING");
        assertThat(end.out()).contains("\"event\":\"stopped\"");
        assertThat(InetAddress.getLoopbackAddress()).isNotNull();
        assertThat(new String(Files.readAllBytes(profile), StandardCharsets.UTF_8)).contains("device-uuid");
    }

    /** Starts a hub on a free port of loopback and gives its address. */
    private String startHub() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "hub=127.0.0.1", "client", "server").code()).isZero();
        TestSite.Running hub = site.start("--output", "jsonl", "sc", "hub", "--listen", "127.0.0.1:0",
                certs.resolve("hub.pem").toString(), certs.resolve("hub-key.pem").toString(), "--ca",
                certs.resolve("ca.pem").toString(), "--duration", "60s");
        assertThat(hub.waitFor("\"event\":\"started\"")).as("the hub starts").isTrue();
        Matcher m = Pattern.compile("wss://127\\.0\\.0\\.1:[0-9]+").matcher(hub.out().toString());
        assertThat(m.find()).isTrue();
        return m.group();
    }

    /** The BACnet/SC settings of a node, in one line of YAML. */
    private String settings(String hub, String node) {
        return "{ hubs: [\"" + hub + "\"], certificate: " + certs.resolve(node + ".pem") + ", key: { file: "
                + certs.resolve(node + "-key.pem") + " }, ca: [" + certs.resolve("ca.pem") + "], device-uuid: "
                + UUID.randomUUID() + " }\n";
    }

    private Path profile(String hub, String node) throws Exception {
        return Files.writeString(dir.resolve(node + ".yaml"), settings(hub, node));
    }

    private static void running(TestSite.Running r) throws Exception {
        if (!r.waitFor("running:")) {
            CliRun failed = r.end();
            throw new AssertionError("exit " + failed.code() + ": " + failed.err());
        }
    }

    @Test
    void serveIsADeviceBehindTheHubAndRefusesWrites() throws Exception {
        String hub = startHub();
        Path file = Files.writeString(dir.resolve("serve.yaml"), """
                device: { instance: 4104, name: Served }
                writes: { allow-from: [127.0.0.1] }
                objects:
                  - { id: "analog-value,1", name: Level, value: 5, writable: true }
                secure-connect: """ + " " + settings(hub, "server"));
        TestSite.Running serve = site.start("serve", file.toString(), "--duration", "60s");
        running(serve);
        String client = profile(hub, "client").toString();
        CliRun r = site.runWithoutTimeouts("--sc-profile", client, "read", "4104", "av:1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("5.0");
        r = site.runWithoutTimeouts("--sc-profile", client, "read", "4104", "network-port,1", "object-name");
        assertThat(r.code()).as(r.err()).isZero();
        r = site.runWithoutTimeouts("--sc-profile", client, "write", "4104", "av:1", "6", "--priority", "16",
                "--yes");
        assertThat(r.code()).as("a requester behind a hub has no IP address").isEqualTo(4);
        assertThat(r.err()).contains("write-access-denied");
        serve.interrupt();
        assertThat(serve.out().toString()).contains("start: BACnet/SC, hub " + hub, "stopped");
    }

    /** Starts serve behind the hub with writes.allow-secure-connect, and writes to the device from a client. */
    private void writeOverSecureConnect(String device, String config) throws Exception {
        String hub = startHub();
        Path file = Files.writeString(dir.resolve("serve.yaml"), config + "writes: { allow-secure-connect: true }\n"
                + "secure-connect: " + settings(hub, "server"));
        TestSite.Running serve = site.start("serve", file.toString(), "--duration", "60s");
        running(serve);
        String client = profile(hub, "client").toString();
        CliRun r = site.runWithoutTimeouts("--sc-profile", client, "write", device, "av:1", "6", "--priority", "16",
                "--yes");
        assertThat(r.code()).as(r.err()).isZero();
        r = site.runWithoutTimeouts("--sc-profile", client, "read", device, "av:1");
        assertThat(r.out()).contains("6.0");
        r = site.runWithoutTimeouts("--sc-profile", client, "write", device, "av:2", "6", "--priority", "16",
                "--yes");
        assertThat(r.code()).as("the second lock: av:2 is not writable").isEqualTo(4);
        assertThat(serve.out().toString()).contains("writes: permitted from every node of the BACnet/SC hub");
        serve.interrupt();
    }

    private static final String TWO_VALUES = """
              - { id: "analog-value,1", name: Level, value: 5, writable: true }
              - { id: "analog-value,2", name: Fixed, value: 5 }
            """;

    @Test
    void aNodeOfTheHubWritesWhenTheFileAllowsIt() throws Exception {
        writeOverSecureConnect("4104", "device: { instance: 4104, name: Served }\nobjects:\n" + TWO_VALUES);
    }

    @Test
    void aNodeOfTheHubWritesToADeviceBehindTheGatewayWhenTheFileAllowsIt() throws Exception {
        writeOverSecureConnect("4101", "gateway: { instance: 4000, name: Gateway, network: 1, virtual-network: 4001 }\n"
                + "devices:\n  - device: { instance: 4101, name: Room 101 }\n    objects:\n"
                + TWO_VALUES.indent(4));
    }

    /** The keys of alarms for a hub: nobody without them, whatever the address lists say; every node with them. */
    private void alarmsOverSecureConnect(String device, String config) throws Exception {
        String hub = startHub();
        String client = profile(hub, "client").toString();
        String[][] changes = {{"recipients", "add", device, "nc:1", "device:4105"},
                {"recipients", "subscribe", device, "nf:1", "device:4105"}, {"ack", device, "ai:1", "to-offnormal"}};
        for (boolean allowed : new boolean[] {false, true}) {
            Path file = Files.writeString(dir.resolve("serve.yaml"), config + (allowed
                    ? "alarms: { acknowledge-secure-connect: true, recipients-secure-connect: true }\n"
                    : "alarms: { acknowledge-from: [127.0.0.1], recipients-from: [127.0.0.1] }\n"
                    + "writes: { allow-secure-connect: true }\n") + "secure-connect: " + settings(hub, "server"));
            TestSite.Running serve = site.start("serve", file.toString(), "--duration", "60s");
            running(serve);
            String events = "";
            for (int i = 0; i < 20 && !events.contains("high-limit"); i++) { // found by the work of each second
                Thread.sleep(250);
                events = site.runWithoutTimeouts("--sc-profile", client, "alarms", device).out();
            }
            assertThat(events).contains("high-limit");
            for (String[] change : changes) {
                List<String> args = new ArrayList<>(List.of("--sc-profile", client, "--yes"));
                args.addAll(List.of(change));
                CliRun r = site.runWithoutTimeouts(args.toArray(String[]::new));
                assertThat(r.code()).as(String.join(" ", change) + r.err()).isEqualTo(allowed ? 0 : 4);
            }
            String who = allowed ? "every node of the BACnet/SC hub" : "nowhere";
            assertThat(serve.out().toString()).contains("alarms: acknowledged from " + who
                    + "; recipients changed from " + who);
            serve.interrupt();
        }
    }

    private static final String ALARMS = """
              - { id: ai:1, name: Level, value: 90, alarm: { class: 1, high: 80 } }
              - { id: nc:1, name: Critical, notify: { ack-required: [to-offnormal] } }
              - { id: nf:1, name: Forwarder }
            """;

    @Test
    void aNodeOfTheHubHandlesAlarmsOnlyWhenTheFileAllowsIt() throws Exception {
        alarmsOverSecureConnect("4104", "device: { instance: 4104, name: Served }\nobjects:\n" + ALARMS);
    }

    @Test
    void aNodeOfTheHubHandlesTheAlarmsOfADeviceBehindTheGatewayOnlyWhenTheFileAllowsIt() throws Exception {
        alarmsOverSecureConnect("4101", "gateway: { instance: 4000, name: Gateway, network: 1, virtual-network: 4001 }\n"
                + "devices:\n  - device: { instance: 4101, name: Room 101 }\n    objects:\n" + ALARMS.indent(4));
    }

    @Test
    void anAlarmReachesTheEventLogOfAnotherNodeOfTheHub() throws Exception {
        String hub = startHub();
        Path receiver = Files.writeString(dir.resolve("receiver.yaml"), """
                device: { instance: 4105, name: Receiver }
                objects:
                  - { id: el:1, name: Events }
                secure-connect: """ + " " + settings(hub, "client"));
        TestSite.Running logs = site.start("serve", receiver.toString(), "--duration", "60s");
        running(logs);
        Path file = Files.writeString(dir.resolve("serve.yaml"), """
                device: { instance: 4104, name: Served }
                objects:
                  - { id: ai:1, name: Level, value: 90, alarm: { class: 1, high: 80, delay: 1s } }
                  - { id: nc:1, name: Critical, notify: { recipients: [{ to: "device:4105", confirmed: true }] } }
                secure-connect: """ + " " + settings(hub, "server"));
        TestSite.Running serve = site.start("serve", file.toString(), "--duration", "60s");
        running(serve);
        String client = profile(hub, "client").toString();
        CliRun r = null;
        for (int i = 0; i < 20 && (r == null || !r.out().contains("high-limit")); i++) {
            Thread.sleep(500);
            r = site.runWithoutTimeouts("--sc-profile", client, "--output", "csv", "event-log", "4105", "el:1");
        }
        assertThat(r.out()).as(r.err() + serve.out()).contains("high-limit", "4104");
        serve.interrupt();
        logs.interrupt();
    }

    private Path served(String hub) throws Exception {
        return Files.writeString(dir.resolve("serve.yaml"), "device: { instance: 4104, name: Served }\nobjects:\n"
                + TWO_VALUES + "secure-connect: " + settings(hub, "server"));
    }

    @Test
    void serveWaitsForAnAbsentHub() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "hub=127.0.0.1", "client", "server").code()).isZero();
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        String hub = "wss://127.0.0.1:" + port;
        TestSite.Running serve = site.start("serve", served(hub).toString(), "--duration", "60s");
        assertThat(serve.waitFor("next try in 2s")).as(serve.out().toString()).isTrue();
        site.start("sc", "hub", "--listen", "127.0.0.1:" + port, certs.resolve("hub.pem").toString(),
                certs.resolve("hub-key.pem").toString(), "--ca", certs.resolve("ca.pem").toString(), "--duration",
                "60s");
        running(serve);
        assertThat(serve.out().toString()).contains("hub: no BACnet/SC hub connection").doesNotContain("stopped");
        CliRun r = site.runWithoutTimeouts("--sc-profile", profile(hub, "client").toString(), "read", "4104", "av:1");
        assertThat(r.code()).as(r.err()).isZero();
        serve.interrupt();
    }

    @Test
    void theWaitForAnAbsentHubEndsWithTheProcessOrTheDuration() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "server").code()).isZero();
        String file = served("wss://127.0.0.1:1").toString();
        TestSite.Running serve = site.start("serve", file);
        assertThat(serve.waitFor("next try in")).as(serve.out().toString()).isTrue();
        serve.interrupt();
        CliRun end = serve.end();
        assertThat(end.code()).isZero();
        assertThat(end.out()).endsWith("stopped\n");
        CliRun r = site.runWithoutTimeouts("serve", file, "--duration", "2s");
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.err()).contains("no BACnet/SC hub connection");
    }

    @Test
    void serveStopsAtOnceWhenTheHubHasACertificateOfAnotherAuthority() throws Exception {
        String hub = startHub();
        Path other = dir.resolve("other");
        assertThat(site.run("sc", "cert", other.toString(), "server").code()).isZero();
        String mine = settings(hub, "server").replace(certs.toString(), other.toString());
        Path file = Files.writeString(dir.resolve("serve.yaml"), "device: { instance: 4104, name: Served }\nobjects:\n"
                + TWO_VALUES + "secure-connect: " + mine);
        CliRun r = site.runWithoutTimeouts("serve", file.toString(), "--duration", "60s");
        assertThat(r.code()).isEqualTo(1);
        assertThat(r.err()).contains("device 4104 cannot start: no BACnet/SC hub connection");
        assertThat(r.out()).doesNotContain("next try");
    }

    @Test
    void theGatewayOfServeRoutesFromTheHub() throws Exception {
        String hub = startHub();
        Path file = Files.writeString(dir.resolve("serve.yaml"), """
                gateway: { instance: 4000, name: Gateway, network: 1, virtual-network: 4001 }
                devices:
                  - device: { instance: 4101, name: Room 101 }
                    objects:
                      - { id: "analog-value,1", name: Level, value: 5 }
                secure-connect: """ + " " + settings(hub, "server"));
        TestSite.Running serve = site.start("serve", file.toString(), "--duration", "60s");
        running(serve);
        String client = profile(hub, "client").toString();
        CliRun r = site.runWithoutTimeouts("--sc-profile", client, "read", "4101", "av:1");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("5.0");
        r = site.runWithoutTimeouts("--sc-profile", client, "read", "4000", "network-port,1", "network-number");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("\"value\":1}");
        serve.interrupt();
    }

    @Test
    void simIsADeviceBehindTheHub() throws Exception {
        String ede = dir.resolve("ede").toString();
        try (TestSite source = new TestSite(dir.resolve("source"))) {
            assertThat(source.run("ede", "export", "6001", "--dir", ede, "--prefix", "Plant").code()).isZero();
        }
        String hub = startHub();
        TestSite.Running sim = site.start("--sc-profile", profile(hub, "server").toString(), "sim", "--ede", ede,
                "--prefix", "Plant", "--device", "6001", "--duration", "60s");
        running(sim);
        CliRun r = site.runWithoutTimeouts("--sc-profile", profile(hub, "client").toString(), "read", "6001", "ai:1");
        assertThat(r.code()).as(r.err()).isZero();
        sim.interrupt();
    }

    /** The permissions of sim behind a hub: nobody by default, every node of the hub with the word secure-connect. */
    private void simOverSecureConnect(String... mode) throws Exception {
        String hub = startHub();
        String client = profile(hub, "client").toString();
        String server = profile(hub, "server").toString();
        Path plant = dir.resolve("sim.yaml");
        Path snapshot = dir.resolve("plant.json");
        Files.writeString(plant, "device: { instance: 4104, name: Served }\nobjects:\n" + ALARMS
                + "  - { id: \"analog-value,1\", name: Setpoint, writable: true, value: 5 }\nsecure-connect: "
                + settings(hub, "server"));
        TestSite.Running serve = site.start("serve", plant.toString(), "--duration", "60s");
        running(serve);
        CliRun taken = site.runWithoutTimeouts("--sc-profile", client, "snapshot", "4104", "--file",
                snapshot.toString());
        assertThat(taken.code()).as(taken.err()).isZero();
        serve.interrupt();
        String[][] changes = {{"write", "4104", "av:1", "6", "--priority", "8"},
                {"recipients", "add", "4104", "nc:1", "device:4105"}, {"ack", "4104", "ai:1", "to-offnormal"}};
        for (boolean allowed : new boolean[] {false, true}) {
            List<String> args = new ArrayList<>(List.of("--sc-profile", server, "sim", "--from", snapshot.toString(),
                    "--duration", "60s"));
            args.addAll(List.of(mode));
            if (allowed) {
                args.addAll(List.of("--allow-write", "secure-connect", "--allow-ack", "secure-connect",
                        "--allow-recipients", "secure-connect"));
            }
            TestSite.Running sim = site.start(args.toArray(String[]::new));
            running(sim);
            String events = "";
            for (int i = 0; i < 20 && !events.contains("high-limit"); i++) {
                Thread.sleep(250);
                events = site.runWithoutTimeouts("--sc-profile", client, "alarms", "4104").out();
            }
            assertThat(events).contains("high-limit");
            for (String[] change : changes) {
                List<String> run = new ArrayList<>(List.of("--sc-profile", client, "--yes"));
                run.addAll(List.of(change));
                CliRun r = site.runWithoutTimeouts(run.toArray(String[]::new));
                assertThat(r.code()).as(String.join(" ", change) + r.err()).isEqualTo(allowed ? 0 : 4);
            }
            assertThat(sim.out().toString()).contains("writes: " + (allowed
                    ? "permitted from every node of the BACnet/SC hub" : "refused"));
            sim.interrupt();
        }
    }

    @Test
    void aNodeOfTheHubChangesASimulatedDeviceOnlyWhenTheOptionsAllowIt() throws Exception {
        simOverSecureConnect("--device", "4104");
    }

    @Test
    void aNodeOfTheHubChangesASimulatedDeviceBehindTheGatewayOnlyWhenTheOptionsAllowIt() throws Exception {
        simOverSecureConnect("--gateway", "7000", "--network", "5", "--virtual-network", "6");
    }

    @Test
    void anAddressPermitsNothingBehindAHubAndTheHubNeedsBacnetSc() throws Exception {
        String ede = dir.resolve("ede").toString();
        try (TestSite source = new TestSite(dir.resolve("source"))) {
            assertThat(source.run("ede", "export", "6001", "--dir", ede, "--prefix", "Plant").code()).isZero();
        }
        String[] sim = {"sim", "--ede", ede, "--prefix", "Plant", "--device", "6001"};
        String hub = "wss://127.0.0.1:1"; // never reached
        List<String> args = new ArrayList<>(List.of("--sc-profile", profile(hub, "server").toString()));
        args.addAll(List.of(sim));
        args.addAll(List.of("--allow-write", "192.0.2.1"));
        CliRun r = site.run(args.toArray(String[]::new));
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("a node of a BACnet/SC hub has no IP address");
        args = new ArrayList<>(List.of(sim));
        args.addAll(List.of("--allow-ack", "secure-connect"));
        r = site.run(args.toArray(String[]::new));
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("--allow-ack: secure-connect needs a BACnet/SC network");
    }

    @Test
    void dnsNamesAreCheckedWithoutARegularExpression() {
        assertThat(ScCommand.dnsName("hub.example")).isTrue();
        assertThat(ScCommand.dnsName("a-1.b2")).isTrue();
        assertThat(ScCommand.dnsName("a".repeat(63))).isTrue();
        assertThat(ScCommand.dnsName("")).isFalse();
        assertThat(ScCommand.dnsName("-a")).isFalse();
        assertThat(ScCommand.dnsName("a-")).isFalse();
        assertThat(ScCommand.dnsName("a-.b")).isFalse();
        assertThat(ScCommand.dnsName("a..b")).isFalse();
        assertThat(ScCommand.dnsName(".a")).isFalse();
        assertThat(ScCommand.dnsName("a.")).isFalse();
        assertThat(ScCommand.dnsName("a_b")).isFalse();
        assertThat(ScCommand.dnsName("a".repeat(64))).isFalse();
        assertThat(ScCommand.dnsName(("a".repeat(63) + ".").repeat(4) + "a")).as("over 253").isFalse();
    }

    @Test
    void hubRefusesSettingsThatAreNotValid() throws Exception {
        assertThat(site.run("sc", "cert", certs.toString(), "hub").code()).isZero();
        String cert = certs.resolve("hub.pem").toString();
        String key = certs.resolve("hub-key.pem").toString();
        String ca = certs.resolve("ca.pem").toString();
        assertThat(site.run("sc", "hub", "--listen", "127.0.0.1", cert, key, "--ca", ca).err())
                .contains("give the port too");
        assertThat(site.run("sc", "hub", "--listen", "127.0.0.1:0", cert + ".x", key, "--ca",
                ca).err()).contains("is not a file that can be read");
        assertThat(site.run("sc", "hub", "--listen", "127.0.0.1:0", cert, key, "--ca", ca,
                "--device", "4194303").err()).contains("--device: must be 0 to 4194302");
        assertThat(site.run("sc", "hub", "--listen", "127.0.0.1:0", cert, key, "--ca", ca,
                "--max-connections", "0").err()).contains("--max-connections: must be 1 to 1000");
        assertThat(site.run("sc").err()).contains("bacnet sc needs a command: hub or cert");
    }
}
