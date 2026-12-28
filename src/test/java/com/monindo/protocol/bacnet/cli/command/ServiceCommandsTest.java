package com.monindo.protocol.bacnet.cli.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.cli.CliRun;
import com.monindo.protocol.bacnet.cli.ScriptedDevice;
import com.monindo.protocol.bacnet.cli.TestSite;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.type.AccessToken;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryParameters;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditLogRecord;
import com.monindo.protocol.bacnet.type.AuditLogRecordResult;
import com.monindo.protocol.bacnet.type.AuditNotification;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AuditTimeDatum;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.AuthorizationConstraint;
import com.monindo.protocol.bacnet.type.AuthorizationScope;
import com.monindo.protocol.bacnet.type.AuthorizationServer;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.DateTime;
import com.monindo.protocol.bacnet.type.GroupChannelValue;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.Recipient;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.TextMessageClass;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The commands of the less common services: what they send, what they show, and that nothing leaves without the gate. */
class ServiceCommandsTest {

    private static final int DEVICE = 1009;
    private static final DateTime NOON = new DateTime(new BACnetValue.Date(2026, 12, 25, 5),
            new BACnetValue.Time(12, 0, 0, 0));

    @TempDir
    Path dir;
    private TestSite site;
    private ScriptedDevice device;

    @BeforeEach
    void start() throws Exception {
        site = TestSite.empty(dir);
        device = site.addScripted(DEVICE, (byte) 9);
    }

    @AfterEach
    void stop() {
        site.close();
        assertThat(device.received).noneMatch(r -> r.startsWith("failure"));
    }

    private static <T> T decode(Datatype<T> type, byte[] parameters) throws DecodeException {
        assertThat(parameters).as("the request arrived").isNotNull();
        return ServiceCodec.decode(type, parameters, DecodeLimits.DEFAULT);
    }

    private static <T> byte[] encode(Datatype<T> type, T value) {
        return ServiceCodec.encode(type, value, 1470);
    }

    private static BACnetValue.CharacterString text(String s) {
        return BACnetValue.CharacterString.of(s);
    }

    /** Waits for an unconfirmed request: nothing answers it. */
    private byte[] unconfirmed(int service) throws InterruptedException {
        for (int i = 0; i < 100 && device.parameters(1000 + service) == null; i++) {
            Thread.sleep(20);
        }
        return device.parameters(1000 + service);
    }

    @Test
    void aValueThatIsNotCommandableIsWrittenWithoutThePriorityOfTheSite() throws Exception {
        ObjectIdentifier av2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
        device.put(av2, PropertyIdentifier.PRESENT_VALUE, new BACnetValue.Real(5f));
        CliRun r = site.run("--yes", "write", "1009", "av:2", "6");
        assertThat(r.code()).as(r.err()).isZero();
        Files.writeString(site.sites().resolve("plant.yaml"), "default-priority: 8\n");
        r = site.run("--site", "plant", "--yes", "write", "1009", "av:2", "7");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.err()).contains("the default priority of the site is not sent");
        assertThat(device.get(av2, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(7f));
        device.put(av2, PropertyIdentifier.DESCRIPTION, text("old"));
        r = site.run("--site", "plant", "--yes", "--output", "json", "write", "1009", "av:2", "new", "--property",
                "description");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).as("no priority on another property").doesNotContain("\"priority\":8");
        assertThat(device.get(av2, PropertyIdentifier.DESCRIPTION)).isEqualTo(text("new"));
        r = site.run("--yes", "write", "1009", "av:2", "8", "--priority", "8");
        assertThat(r.code()).as("a priority that the person gives is sent").isNotZero();
        assertThat(r.err()).contains("or refuses the write", "write-access-denied");
        assertThat(device.get(av2, PropertyIdentifier.PRESENT_VALUE)).isEqualTo(new BACnetValue.Real(7f));
    }

    @Test
    void writeGroupGoesToADeviceOrToEveryDevice() throws Exception {
        CliRun r = site.run("--yes", "write-group", "7", "3=75", "4=active", "5=unsigned:2@9", "6=null", "7=text:a@b",
                "--to", "1009", "--priority", "8", "--inhibit-delay");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(decode(WriteGroupRequest.TYPE, unconfirmed(ServiceChoice.WRITE_GROUP))).isEqualTo(
                new WriteGroupRequest(7, 8, List.of(
                        new GroupChannelValue(3, new ChannelValue.OfReal(75), Optional.empty()),
                        new GroupChannelValue(4, new ChannelValue.OfEnumerated(1), Optional.empty()),
                        new GroupChannelValue(5, new ChannelValue.OfUnsigned(2), Optional.of(9L)),
                        new GroupChannelValue(6, new ChannelValue.OfNull(), Optional.empty()),
                        new GroupChannelValue(7, new ChannelValue.OfCharacterString(text("a@b")), Optional.empty())),
                        Optional.of(true)));
        assertThat(r.err()).contains("no device answers this service");

        r = site.run("--yes", "write-group", "9", "0=1.5", "--everyone", "--priority", "10");
        assertThat(r.code()).as(r.err()).isZero();
        for (int i = 0; i < 100 && decode(WriteGroupRequest.TYPE, unconfirmed(ServiceChoice.WRITE_GROUP)).groupNumber()
                != 9; i++) {
            Thread.sleep(20);
        }
        Map<?, ?> change = change(r);
        assertThat(change.get("device")).isNull();
        assertThat(change.get("target")).isEqualTo("every device");
        String audit = Files.readString(site.state().resolve("audit.jsonl"));
        assertThat(audit.lines().toList()).hasSize(2).last().asString().contains("\"target\":\"every device\"",
                "\"service\":\"write-group\"", "\"result\":\"ok\"");
        assertThat(site.onTerminal("audit", "log").out()).contains("every device");
        assertThat(site.run("--yes", "undo").err()).contains("write-group cannot be taken back")
                .doesNotContain("device null");
    }

    private static Map<?, ?> change(CliRun r) throws Exception {
        return (Map<?, ?>) ((List<?>) JsonReader.readObject(r.out()).get("changes")).get(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"3=75|give --to DEVICE or --everyone", "3=75 --everyone|--priority",
        "3 --everyone --priority 8|expected CHANNEL=VALUE", "3=x --everyone --priority 8|the value is",
        "3=1@17 --everyone --priority 8|1 to 16", "65536=1 --everyone --priority 8|0 to 65535",
        "3=1 3=2 --everyone --priority 8|given twice", "3=1 --everyone --priority 8 --layout x|--layout",
        "3=unsigned:-1 --everyone --priority 8|the value is", "3=1e99 --everyone --priority 8|the value is"})
    void aBadGroupWriteIsRefused(String arguments, String message) {
        List<String> all = new ArrayList<>(List.of("--yes", "write-group", "7"));
        all.addAll(List.of(arguments.split(" ")));
        CliRun r = site.run(all.toArray(String[]::new));
        assertThat(r.code()).as(r.out()).isEqualTo(2);
        assertThat(r.err()).contains(message);
        assertThat(device.received).isEmpty();
    }

    @Test
    void aPrivateTransferShowsTheResultOfTheDevice() throws Exception {
        device.answer(ServiceChoice.CONFIRMED_PRIVATE_TRANSFER, p -> encode(PrivateTransfer.TYPE,
                new PrivateTransfer(999, 5, Optional.of(new BACnetValue.Unsigned(42)))));
        CliRun r = site.run("--yes", "private-transfer", "1009", "999", "5", "--params",
                "{\"type\":\"real\",\"value\":1.5}");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(JsonReader.readObject(r.out()).get("result").toString()).contains("42");
        assertThat(decode(PrivateTransfer.TYPE, device.parameters(ServiceChoice.CONFIRMED_PRIVATE_TRANSFER)))
                .isEqualTo(new PrivateTransfer(999, 5, Optional.of(new BACnetValue.Real(1.5f))));
        assertThat(site.onTerminal("--yes", "private-transfer", "1009", "999", "5").out()).contains("result: 42");
        assertThat(site.run("--yes", "private-transfer", "1009", "999", "5", "--unconfirmed").code()).isZero();
        assertThat(decode(PrivateTransfer.TYPE, unconfirmed(ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER)).vendorId())
                .isEqualTo(999);
        assertThat(site.run("--yes", "private-transfer", "1009", "999", "5", "--params", "{").code()).isEqualTo(2);
    }

    @Test
    void aTextMessageAndALifeSafetyOperationSayWhoSendsThem() throws Exception {
        assertThat(site.run("--yes", "text-message", "1009", "Hello").code()).as("the device rejects it").isEqualTo(4);
        device.answer(ServiceChoice.CONFIRMED_TEXT_MESSAGE, p -> null)
                .answer(ServiceChoice.LIFE_SAFETY_OPERATION, p -> null);
        CliRun r = site.run("--yes", "text-message", "1009", "Filter due", "--class", "maintenance", "--urgent",
                "--source-device", "12");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(decode(TextMessage.TYPE, device.parameters(ServiceChoice.CONFIRMED_TEXT_MESSAGE))).isEqualTo(
                new TextMessage(ObjectIdentifier.of(ObjectType.DEVICE, 12),
                        Optional.of(new TextMessageClass.OfCharacter(text("maintenance"))), 1, text("Filter due")));
        r = site.run("--yes", "life-safety", "1009", "reset-alarm", "life-safety-zone,4", "--source", "J. Doe",
                "--process-id", "3");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(decode(LifeSafetyOperationRequest.TYPE, device.parameters(ServiceChoice.LIFE_SAFETY_OPERATION)))
                .isEqualTo(new LifeSafetyOperationRequest(3, text("J. Doe"), 5,
                        Optional.of(ObjectIdentifier.of(ObjectType.LIFE_SAFETY_ZONE, 4))));
        assertThat(site.run("--yes", "life-safety", "1009", "silence").code()).isZero();
        assertThat(decode(LifeSafetyOperationRequest.TYPE, device.parameters(ServiceChoice.LIFE_SAFETY_OPERATION))
                .objectIdentifier()).isEmpty();
        assertThat(site.run("--yes", "life-safety", "1009", "explode").code()).isEqualTo(2);
        assertThat(site.run("--yes", "life-safety", "1009", "none").code()).isEqualTo(2);
    }

    @Test
    void aListenerSeesTheBroadcasts() throws Exception {
        TestSite.Running listen = site.start("--output", "jsonl", "listen", "--messages", "--count", "3",
                "--duration", "20s");
        Thread.sleep(1500); // the listener must have its link: a broadcast comes once
        assertThat(site.run("--yes", "who-am-i", "--vendor", "999", "--model", "VAV", "--serial", "A1").code())
                .isZero();
        CliRun r = site.run("--yes", "you-are", "--vendor", "999", "--model", "VAV", "--serial", "A1", "--instance",
                "1200", "--mac", "0A");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(site.run("--yes", "write-group", "7", "3=75", "--everyone", "--priority", "8").code()).isZero();
        CliRun l = listen.end();
        assertThat(l.code()).as(l.err()).isZero();
        assertThat(l.out()).contains("\"schema\":\"bacnet-cli/listen-message/1\"", "\"kind\":\"who-am-i\"",
                "\"serial\":\"A1\"", "\"kind\":\"you-are\"", "\"instance\":1200", "\"mac\":\"0a\"",
                "\"kind\":\"write-group\"", "\"channel\":3");
        assertThat(site.run("--yes", "you-are", "--vendor", "9", "--model", "V", "--serial", "1").code())
                .as("nothing to give").isEqualTo(2);
        assertThat(site.run("listen", "--messages", "--device", "1009").code()).isEqualTo(2);
    }

    @Test
    void timeSynchronizationGoesToEveryDeviceOnce() {
        CliRun r = site.run("--yes", "time-sync", "--everyone", "--utc");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("\"broadcast\": \"utc-time-synchronization\"");
        assertThat(site.onTerminal("--yes", "time-sync", "--everyone", "--local").out()).contains("sent: ");
        for (String bad : new String[] {"", "--utc --local", "--utc --all", "--utc 1009"}) {
            List<String> all = new ArrayList<>(List.of("--yes", "time-sync", "--everyone"));
            all.addAll(bad.isEmpty() ? List.of() : List.of(bad.split(" ")));
            assertThat(site.run(all.toArray(String[]::new)).code()).as(bad).isEqualTo(2);
        }
    }

    private static AuditLogRecordResult record(long sequence) {
        return new AuditLogRecordResult(sequence, new AuditLogRecord(NOON, new AuditTimeDatum.OfAuditNotification(
                new AuditNotification(Optional.empty(), Optional.empty(), new Recipient.OfDevice(
                        ObjectIdentifier.of(ObjectType.DEVICE, 12)), Optional.empty(), 1,
                        Optional.of(text("operator \u001b[31m")), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty(), new Recipient.OfDevice(ObjectIdentifier.of(ObjectType.DEVICE, 1002)),
                        Optional.of(ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1)),
                        Optional.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE)), Optional.of(8L),
                        Optional.of(new BACnetValue.Real(sequence)), Optional.empty(), Optional.empty()))));
    }

    @Test
    void anAuditLogIsReadInPagesUpToTheLimit() throws Exception {
        ObjectIdentifier log = ObjectIdentifier.of(ObjectType.AUDIT_LOG, 1);
        List<AuditLogQueryRequest> asked = new ArrayList<>();
        device.answer(ServiceChoice.AUDIT_LOG_QUERY, p -> {
            try {
                AuditLogQueryRequest q = decode(AuditLogQueryRequest.TYPE, p);
                asked.add(q);
                long from = q.startAtSequenceNumber().orElse(1L);
                return encode(AuditLogQueryAck.TYPE, new AuditLogQueryAck(log, LongStream.rangeClosed(from,
                        Math.min(7, from + 2)).mapToObj(ServiceCommandsTest::record).toList(), from + 2 >= 7));
            } catch (DecodeException e) {
                throw new IllegalStateException(e);
            }
        });
        CliRun r = site.run("audit-query", "1009", "audit-log,1", "--target", "1002", "--object", "av:1",
                "--property", "pv", "--operation", "write,create", "--result", "failed");
        assertThat(r.code()).as(r.err()).isZero();
        Map<String, Object> doc = JsonReader.readObject(r.out());
        assertThat(doc).containsEntry("count", 7L).containsEntry("truncated", null);
        assertThat(asked).hasSize(3);
        assertThat(asked.get(1).startAtSequenceNumber()).contains(4L);
        assertThat(asked.get(0).queryParameters()).isInstanceOfSatisfying(AuditLogQueryParameters.OfByTarget.class,
                q -> {
                    assertThat(q.value().operations().orElseThrow().write()).isTrue();
                    assertThat(q.value().operations().orElseThrow().read()).isFalse();
                    assertThat(q.value().successfulActionsOnly()).isEqualTo(2);
                });
        CliRun table = site.onTerminal("audit-query", "1009", "audit-log,1", "--source", "12", "--limit", "2");
        assertThat(table.code()).as("more records than the limit").isEqualTo(6);
        assertThat(table.out()).contains("write", "device:1002 analog-value,1 present-value", "ok")
                .doesNotContain("\u001b");

        device.answer(ServiceChoice.AUDIT_LOG_QUERY, p -> encode(AuditLogQueryAck.TYPE,
                new AuditLogQueryAck(log, List.of(record(1)), false)));
        assertThat(site.run("audit-query", "1009", "audit-log,1", "--source", "12").code())
                .as("a log that repeats itself ends the command").isEqualTo(4);
        for (String bad : new String[] {"", "--source 1 --target 1", "--source 1 --property pv",
            "--target 1 --operation x", "--target 1 --result x", "--target 1 --limit 0"}) {
            List<String> all = new ArrayList<>(List.of("audit-query", "1009", "audit-log,1"));
            all.addAll(bad.isEmpty() ? List.of() : List.of(bad.split(" ")));
            assertThat(site.run(all.toArray(String[]::new)).code()).as(bad).isEqualTo(2);
        }
    }

    @Test
    void aTokenGoesToAPrivateFileAndItsSignatureIsNeverShown() throws Exception {
        device.answer(ServiceChoice.AUTH_REQUEST, p -> encode(AuthResponse.TYPE, new AuthResponse.OfTokenResponse(
                new AccessToken(1, NOON, List.of(2L), Optional.empty(), Optional.of(NOON), 3,
                        new AuthorizationConstraint(0, 0), Optional.empty(), 4,
                        new BACnetValue.OctetString(new byte[] {(byte) 0xCA, (byte) 0xFE, 0x77})))));
        Path file = dir.resolve("token.json");
        CliRun r = site.run("--verbose", "auth-token", "1009", "--client", "3", "--audience", "2,5", "--scope-bit",
                "0,2", "--extended-scope", "x", "--out", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        AuthRequest sent = decode(AuthRequest.TYPE, device.parameters(ServiceChoice.AUTH_REQUEST));
        assertThat(sent).isInstanceOfSatisfying(AuthRequest.OfTokenRequest.class, t -> {
            assertThat(t.value().audience()).containsExactly(2L, 5L);
            assertThat(t.value().scope().orElseThrow().standard())
                    .isEqualTo(new BACnetValue.BitString(true, false, true));
        });
        assertThat(Files.readString(file)).contains("cafe77");
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        }
        assertThat(r.out() + r.err()).doesNotContainIgnoringCase("cafe77");
        CliRun shown = site.onTerminal("auth-token", "1009", "--client", "3", "--audience", "2");
        assertThat(shown.out()).contains("the token is not kept").doesNotContainIgnoringCase("cafe77");
        assertThat(site.run("auth-token", "1009", "--client", "3", "--audience", "2", "--out", file.toString()).code())
                .as("the file exists").isEqualTo(2);
    }

    private static final AuthorizationConstraint CERTIFIED = new AuthorizationConstraint(1, 2);

    /** A token as an authorization server signs it: over the octets that go on the network. */
    private static AccessToken token(long keyId, List<Long> audience, java.security.PrivateKey key) throws Exception {
        AccessToken open = new AccessToken(1_000_000, NOON, audience, Optional.of(NOON), Optional.of(NOON), 300,
                CERTIFIED, Optional.of(new AuthorizationScope(new BACnetValue.BitString(true, false, true, false, false,
                        false, false, false, true), Optional.of(List.of(text("a longer scope of a vendor \u00e9"))))),
                keyId, new BACnetValue.OctetString(new byte[64]));
        byte[] all = encode(AccessToken.TYPE, open);
        byte[] signed = java.util.Arrays.copyOf(all, all.length - 66); // the tag, the length and 64 octets
        assertThat(TokenSignature.signed(open)).isEqualTo(signed);
        java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initSign(key);
        s.update(signed);
        return new AccessToken(open.issuer(), open.issued(), audience, open.notBefore(), open.notAfter(),
                open.client(), open.constraint(), open.scope(), keyId, new BACnetValue.OctetString(s.sign()));
    }

    private static java.security.KeyPair keys(String curve) throws Exception {
        java.security.KeyPairGenerator g = java.security.KeyPairGenerator.getInstance("EC");
        g.initialize(new java.security.spec.ECGenParameterSpec(curve));
        return g.generateKeyPair();
    }

    private void gives(AccessToken token) {
        device.answer(ServiceChoice.AUTH_REQUEST, p -> encode(AuthResponse.TYPE, new AuthResponse.OfTokenResponse(token)));
    }

    private CliRun ask(String... more) {
        List<String> all = new ArrayList<>(List.of("auth-token", "1009", "--client", "300", "--audience=-1,2"));
        all.addAll(List.of(more));
        return site.run(all.toArray(String[]::new));
    }

    @Test
    void aTokenIsKeptOnlyWhenItsSignatureIsTheOneOfTheKey() throws Exception {
        java.security.KeyPair server = keys("secp256r1");
        java.security.KeyPair other = keys("secp256r1");
        Path pem = Files.writeString(dir.resolve("server.pem"), "-----BEGIN PUBLIC KEY-----\n"
                + java.util.Base64.getMimeEncoder().encodeToString(server.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        Path der = Files.write(dir.resolve("other.der"), other.getPublic().getEncoded());
        Path file = dir.resolve("token.json");
        gives(token(1, List.of(-1L, 2L, 70_000L, -40_000L), server.getPrivate()));
        CliRun r = ask("--verify-with", pem.toString(), "--out", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("\"signatureChecked\": true");
        assertThat(((AuthRequest.OfTokenRequest) decode(AuthRequest.TYPE, device.parameters(
                ServiceChoice.AUTH_REQUEST))).value().audience()).as("a group").containsExactly(-1L, 2L);
        Files.delete(file);

        r = ask("--verify-with", der.toString(), "--out", file.toString());
        assertThat(r.code()).isEqualTo(4);
        assertThat(r.err()).contains("the signature of the token is not valid");
        assertThat(file).doesNotExist();
        AccessToken t = token(1, List.of(2L), server.getPrivate());
        gives(new AccessToken(t.issuer(), t.issued(), List.of(3L), t.notBefore(), t.notAfter(), t.client(),
                t.constraint(), t.scope(), t.keyId(), t.signature()));
        assertThat(ask("--verify-with", pem.toString()).code()).as("a changed field").isEqualTo(4);
        gives(new AccessToken(t.issuer(), t.issued(), t.audience(), t.notBefore(), t.notAfter(), t.client(),
                t.constraint(), t.scope(), t.keyId(), new BACnetValue.OctetString(new byte[63])));
        assertThat(ask("--verify-with", pem.toString()).code()).as("a short signature").isEqualTo(4);
        assertThat(ask().out()).contains("\"signatureChecked\": false");
    }

    @Test
    void theKeyOfATokenComesFromADeviceThatTrustsTheServer() throws Exception {
        java.security.KeyPair server = keys("secp256r1");
        ObjectIdentifier self = ObjectIdentifier.of(ObjectType.DEVICE, DEVICE);
        device.put(self, PropertyIdentifier.AUTHORIZATION_SERVER, AuthorizationServer.TYPE.encode(
                new AuthorizationServer(1, Optional.empty(),
                        Optional.of(new BACnetValue.OctetString(server.getPublic().getEncoded())))));
        gives(token(2, List.of(2L), server.getPrivate()));
        CliRun r = ask("--verify-from", "1009");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(r.out()).contains("\"signatureChecked\": true");
        gives(token(2, List.of(2L), keys("secp256r1").getPrivate()));
        assertThat(ask("--verify-from", "1009").err()).contains("not valid for key 2 of device 1009");
        gives(token(1, List.of(2L), server.getPrivate()));
        r = ask("--verify-from", "1009");
        assertThat(r.code()).isEqualTo(4);
        assertThat(r.err()).contains("device 1009 has no usable key 1 for tokens");
    }

    @Test
    void aKeyThatCannotCheckATokenIsRefusedBeforeTheRequest() throws Exception {
        Path text = Files.writeString(dir.resolve("text.pem"), "-----BEGIN PUBLIC KEY-----\n!\n-----END PUBLIC KEY-----");
        Path p384 = Files.write(dir.resolve("p384.der"), keys("secp384r1").getPublic().getEncoded());
        for (Path bad : List.of(text, p384)) {
            CliRun r = ask("--verify-with", bad.toString());
            assertThat(r.code()).as(bad.toString()).isEqualTo(2);
            assertThat(r.err()).contains("is not a P-256 public key");
        }
        assertThat(ask("--verify-with", dir.resolve("absent.pem").toString()).code()).isEqualTo(2);
        assertThat(ask("--verify-with", p384.toString(), "--verify-from", "1009").code()).isEqualTo(2);
        assertThat(device.parameters(ServiceChoice.AUTH_REQUEST)).isNull();
    }

    @Test
    void anOperationIsReportedToTheDeviceThatKeepsTheAuditLog() throws Exception {
        String[] full = {"--yes", "audit-notify", "1009", "--operation", "write", "--source", "12", "--target", "1002",
            "--object", "av:1", "--property", "pv", "--priority", "8", "--value", "21.5", "--error",
            "property:write-access-denied", "--comment", "Night setback", "--user", "7", "--role", "2"};
        assertThat(site.run(full).code()).as("the device rejects it").isEqualTo(4);
        device.answer(ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION, p -> null);
        CliRun r = site.run(full);
        assertThat(r.code()).as(r.err()).isZero();
        AuditNotification n = decode(AuditNotificationRequest.TYPE, device.parameters(
                ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION)).notifications().getFirst();
        assertThat(n.sourceTimestamp()).isPresent();
        assertThat(n).isEqualTo(new AuditNotification(n.sourceTimestamp(), Optional.empty(), new Recipient.OfDevice(
                ObjectIdentifier.of(ObjectType.DEVICE, 12)), Optional.empty(), 1, Optional.of(text("Night setback")),
                Optional.empty(), Optional.empty(), Optional.of(7L), Optional.of(2L), new Recipient.OfDevice(
                ObjectIdentifier.of(ObjectType.DEVICE, 1002)), Optional.of(ObjectIdentifier.of(
                ObjectType.ANALOG_VALUE, 1)), Optional.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE)),
                Optional.of(8L), Optional.of(new BACnetValue.Real(21.5f)), Optional.empty(),
                Optional.of(new BACnetError(ErrorClass.PROPERTY, ErrorCode.WRITE_ACCESS_DENIED))));
        assertThat(Files.readString(site.state().resolve("audit.jsonl"))).contains(
                "\"service\":\"confirmed-audit-notification\"");
        r = site.run("--yes", "audit-notify", "1009", "--operation", "general", "--source", "12", "--target", "12",
                "--unconfirmed");
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(decode(AuditNotificationRequest.TYPE, unconfirmed(ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION))
                .notifications().getFirst().operation()).isEqualTo(15);
        for (String bad : new String[] {"--operation x", "--operation write --property pv",
            "--operation write --value x", "--operation write --error x", "--operation write --error property:x",
            "--operation write --priority 17", "--operation write --user 65536", "--operation write --comment="}) {
            List<String> all = new ArrayList<>(List.of("--yes", "audit-notify", "1009", "--source", "1", "--target",
                    "2"));
            all.addAll(List.of(bad.split(" ")));
            assertThat(site.run(all.toArray(String[]::new)).code()).as(bad).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"audit-notify 1009 --operation write --source 1 --target 2",
        "write-group 7 3=75 --to 1009 --priority 8", "write-group 7 3=75 --everyone --priority 8",
        "private-transfer 1009 999 5", "text-message 1009 Hello", "life-safety 1009 silence",
        "who-am-i --vendor 9 --model M --serial 1", "you-are --vendor 9 --model M --serial 1 --instance 5",
        "time-sync --everyone --utc"})
    void nothingLeavesWithoutTheGate(String command) {
        String[] args = command.split(" ");
        site.answer(false);
        assertThat(site.run(args).code()).as("not confirmed").isEqualTo(5);
        assertThat(site.questions()).hasSize(1);
        assertThat(site.run(with(args, "--read-only")).code()).as("read-only").isEqualTo(5);
        CliRun dry = site.run(with(args, "--dry-run"));
        assertThat(dry.code()).as(dry.err()).isZero();
        assertThat(dry.out()).contains("\"dryRun\": true");
        assertThat(device.received).as("no service of a change")
                .allMatch(r -> r.equals("12") || r.equals("14"));
        assertThat(site.state().resolve("audit.jsonl")).doesNotExist();
    }

    private static String[] with(String[] args, String option) {
        List<String> all = new ArrayList<>(List.of(option));
        all.addAll(List.of(args));
        return all.toArray(String[]::new);
    }
}
