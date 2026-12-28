package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.output.OutputFormat;
import com.monindo.protocol.bacnet.cli.output.Table;
import com.monindo.protocol.bacnet.cli.output.Text;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.Devices;
import com.monindo.protocol.bacnet.type.AccessToken;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.AuthTokenRequest;
import com.monindo.protocol.bacnet.type.AuthorizationScope;
import com.monindo.protocol.bacnet.type.AuthorizationServer;
import com.monindo.protocol.bacnet.type.DateTime;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code bacnet auth-token}: asks an authorization server for an access token. */
@Command(name = "auth-token", description = "Ask the authorization server of a BACnet network for an access token "
        + "(AuthRequest). The token goes to a file that only you can read; its signature is never shown. With "
        + "--verify-with or --verify-from, the command checks the signature, and keeps no token that fails. It "
        + "changes nothing in the device.")
public final class AuthTokenCommand extends BaseCommand {

    /** The schema of the JSON output. */
    public static final String SCHEMA = "bacnet-cli/auth-token/1";

    private static final List<OutputFormat> OUTPUTS = List.of(OutputFormat.TABLE, OutputFormat.JSON);
    /** The schema of the token file. */
    public static final String TOKEN_SCHEMA = "bacnet-cli/access-token/1";
    private static final int MAX_AUDIENCE = 64;
    private static final int MAX_SCOPES = 32;
    /** The most octets of a key file: a P-256 key needs 91 in DER. */
    private static final int MAX_KEY = 4096;

    @Parameters(index = "0", paramLabel = "DEVICE",
            description = "The device: an instance (1001), @Name, an alias of the site, or an address.")
    private String device;

    @Option(names = "--client", paramLabel = "N", required = true,
            description = "The instance of the device that will use the token, 0 to 4194303.")
    private Long client;

    @Option(names = "--audience", paramLabel = "N", required = true, split = ",",
            description = "Who the token is for, at most 64: the instances of devices, or groups as negative numbers. "
                    + "-1 is every device: write --audience=-1.")
    private List<Long> audience = new ArrayList<>();

    @Option(names = "--scope-bit", paramLabel = "N", split = ",",
            description = "The standard scopes to ask for: their bit numbers, 0 to 23. Default: none.")
    private List<Long> bits = new ArrayList<>();

    @Option(names = "--extended-scope", paramLabel = "TEXT",
            description = "A scope of a vendor to ask for. Repeat it, at most 32.")
    private List<String> extended = new ArrayList<>();

    @Option(names = "--verify-with", paramLabel = "FILE",
            description = "Check the signature with this public key of the authorization server, in PEM or DER.")
    private Path keyFile;

    @Option(names = "--verify-from", paramLabel = "DEVICE",
            description = "Check the signature with the key that this device trusts: its Authorization_Server "
                    + "property. Give a device that the token is for. This shows that the device can accept the "
                    + "token; only --verify-with with a file that you trust shows who made it.")
    private String keyFrom;

    @Option(names = "--out", paramLabel = "FILE",
            description = "Write the token, with its signature, to this new file. Without it, the command only shows "
                    + "that the server gives a token.")
    private Path out;

    @Mixin
    private RemoteOptions remote;

    /**
     * Makes the command.
     *
     * @param context the run
     */
    public AuthTokenCommand(Context context) {
        super(context);
    }

    @Override
    public List<OutputFormat> outputs() {
        return OUTPUTS;
    }

    @Override
    public String schema() {
        return SCHEMA;
    }

    @Override
    public Integer call() throws BACnetException, InterruptedException {
        OutputFormat format = context.format("auth-token", OUTPUTS);
        Numbers.check(client, "--client", 0, ObjectIdentifier.WILDCARD_INSTANCE);
        if (audience.size() > MAX_AUDIENCE || extended.size() > MAX_SCOPES) {
            throw new CliException(ExitCode.USAGE, "at most " + MAX_AUDIENCE + " devices and " + MAX_SCOPES
                    + " extended scopes");
        }
        for (Long a : audience) {
            Numbers.check(a, "--audience", Integer.MIN_VALUE, ObjectIdentifier.WILDCARD_INSTANCE - 1);
        }
        java.util.BitSet set = new java.util.BitSet();
        for (Long b : bits) {
            Numbers.check(b, "--scope-bit", 0, 23);
            set.set(b.intValue());
        }
        Path file = out == null ? null : context.host().directory().resolve(out);
        if (file != null && Files.exists(file)) {
            throw new CliException(ExitCode.USAGE, "--out: " + file + " exists already");
        }
        if (keyFile != null && keyFrom != null) {
            throw new CliException(ExitCode.USAGE, "give --verify-with or --verify-from, not both");
        }
        ECPublicKey key = keyFile == null ? null : key();
        Optional<AuthorizationScope> scope = Optional.empty();
        if (!bits.isEmpty() || !extended.isEmpty()) {
            boolean[] standard = new boolean[set.length()];
            for (int i = 0; i < standard.length; i++) {
                standard[i] = set.get(i);
            }
            scope = Optional.of(new AuthorizationScope(new BACnetValue.BitString(standard),
                    extended.isEmpty() ? Optional.empty()
                    : Optional.of(extended.stream().map(BACnetValue.CharacterString::of).toList())));
        }
        Session session = context.session();
        DeviceIdentifier dev = new Devices(context).resolve(device, false, remote.remote()).device();
        context.trace("AuthRequest to device " + dev.instance());
        AuthResponse answer = session.await(session.client().authRequest(dev,
                new AuthRequest.OfTokenRequest(new AuthTokenRequest(client, audience, scope))));
        if (!(answer instanceof AuthResponse.OfTokenResponse t)) {
            throw new CliException(ExitCode.DEVICE_ERROR, "device " + dev.instance() + " did not give a token");
        }
        AccessToken token = t.value();
        if (keyFrom != null) {
            key = trusted(session, token);
        }
        if (key != null && !TokenSignature.valid(token, key)) {
            throw new CliException(ExitCode.DEVICE_ERROR, "the signature of the token is not valid for "
                    + (keyFile != null ? "the key of " + keyFile : "key " + token.keyId() + " of device "
                    + Text.escape(keyFrom)) + ": the token is not kept");
        }
        Map<String, Object> shown = new LinkedHashMap<>();
        shown.put("issuer", token.issuer());
        shown.put("issued", time(token.issued()));
        shown.put("client", token.client());
        shown.put("audience", token.audience());
        shown.put("notBefore", token.notBefore().map(AuthTokenCommand::time).orElse(null));
        shown.put("notAfter", token.notAfter().map(AuthTokenCommand::time).orElse(null));
        shown.put("scope", token.scope().map(s -> Values.json(AuthorizationScope.TYPE.encode(s))).orElse(null));
        shown.put("keyId", token.keyId());
        shown.put("signatureChecked", key != null);
        if (file != null) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", TOKEN_SCHEMA);
            doc.putAll(shown);
            doc.put("signature", HexFormat.of().formatHex(token.signature().octets()));
            doc.put("token", Values.json(AccessToken.TYPE.encode(token)));
            try {
                SecureFiles.write(file, Json.write(doc, true) + "\n");
            } catch (IOException e) {
                throw new CliException(ExitCode.INTERNAL, file + " cannot be written: " + SecureFiles.reason(e));
            }
        }
        if (format == OutputFormat.JSON) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schema", SCHEMA);
            doc.put("device", dev.instance());
            doc.put("token", shown);
            doc.put("file", file == null ? null : file.toString());
            context.println(Json.write(doc, true));
        } else {
            Table table = new Table("FIELD", "VALUE");
            shown.forEach((k, v) -> table.row(k, v == null ? "" : k.equals("scope") ? Json.write(v, false)
                    : v.toString()));
            context.print(table.render());
            context.println(file == null ? "the token is not kept: give --out to write it to a file"
                    : "token: " + file);
        }
        return ExitCode.SUCCESS.code();
    }

    private ECPublicKey key() {
        Path path = context.host().directory().resolve(keyFile);
        try (InputStream in = Files.newInputStream(path)) {
            return TokenSignature.key(in.readNBytes(MAX_KEY));
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, "--verify-with: " + path + " cannot be read: "
                    + SecureFiles.reason(e));
        } catch (GeneralSecurityException e) {
            throw new CliException(ExitCode.USAGE, "--verify-with: " + path
                    + " is not a P-256 public key in PEM or DER");
        }
    }

    /** The key that a device trusts for the tokens with this key number. */
    private ECPublicKey trusted(Session session, AccessToken token) throws BACnetException, InterruptedException {
        DeviceIdentifier target = new Devices(context).resolve(keyFrom, false, Optional.empty()).device();
        BACnetValue value = session.await(session.client().readProperty(target,
                ObjectIdentifier.of(ObjectType.DEVICE, target.instance()), PropertyIdentifier.AUTHORIZATION_SERVER));
        AuthorizationServer server = AuthorizationServer.TYPE.decode(value);
        Optional<BACnetValue.OctetString> key = token.keyId() == 1 ? server.signingKey1()
                : token.keyId() == 2 ? server.signingKey2() : Optional.empty();
        String what = "device " + target.instance() + " has no usable key " + token.keyId() + " for tokens";
        try {
            return TokenSignature.key(key.orElseThrow(() -> new CliException(ExitCode.DEVICE_ERROR, what)).octets());
        } catch (GeneralSecurityException e) {
            throw new CliException(ExitCode.DEVICE_ERROR, what);
        }
    }

    private static String time(DateTime t) {
        return Times.dateTime(t.date(), t.time());
    }
}
