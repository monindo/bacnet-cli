package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.type.AccessToken;
import com.monindo.protocol.bacnet.type.Datatype;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;

/**
 * The signature of an access token: ES256 (ECDSA with P-256 and SHA-256) over the encoded fields before it, as the
 * standard says in clause 17.4.6.
 */
final class TokenSignature {

    /** The octets of an ES256 signature: r, then s. */
    private static final int LENGTH = 64;
    private static final int P256_BITS = 256;
    /** NIST P-256, as Java names it. */
    private static final String P256 = "secp256r1";

    private TokenSignature() {
    }

    /**
     * Reads a public key.
     *
     * @param octets a SubjectPublicKeyInfo, in DER or in PEM
     * @return the key
     * @throws GeneralSecurityException if it is not a public key of the curve P-256
     */
    static ECPublicKey key(byte[] octets) throws GeneralSecurityException {
        byte[] der = octets;
        String text = new String(octets, StandardCharsets.US_ASCII).strip();
        if (text.startsWith("-----BEGIN PUBLIC KEY-----") && text.endsWith("-----END PUBLIC KEY-----")) {
            try {
                der = Base64.getMimeDecoder().decode(text.substring(26, text.length() - 24));
            } catch (IllegalArgumentException e) {
                throw new GeneralSecurityException("the PEM text is not valid", e);
            }
        }
        if (KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der)) instanceof ECPublicKey k
                && k.getParams().getCurve().getField().getFieldSize() == P256_BITS
                && k.getParams().toString().contains(P256)) {
            return k;
        }
        throw new GeneralSecurityException("the key is not on the curve P-256");
    }

    /**
     * Checks a token.
     *
     * @param token the token
     * @param key the public key of the authorization server
     * @return whether the signature is the one of the fields
     */
    static boolean valid(AccessToken token, ECPublicKey key) {
        byte[] signature = token.signature().octets();
        if (signature.length != LENGTH) {
            return false;
        }
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initVerify(key);
            s.update(signed(token));
            return s.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /** The octets that the signature covers: every field but the last one. */
    static byte[] signed(AccessToken token) {
        List<BACnetValue> fields = ((BACnetValue.ValueList) encoded(AccessToken.TYPE, token)).values();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fields.subList(0, fields.size() - 1).forEach(v -> write(out, v));
        return out.toByteArray();
    }

    private static <T> BACnetValue encoded(Datatype<T> type, T value) {
        return type.encode(value);
    }

    /** The encoding of the values that a token can have. */
    private static void write(ByteArrayOutputStream out, BACnetValue value) {
        switch (value) {
            case BACnetValue.Unsigned u -> primitive(out, 2, false, number(u.value(), false));
            case BACnetValue.Signed s -> primitive(out, 3, false, number(s.value(), true));
            case BACnetValue.CharacterString c -> {
                byte[] text = c.encoded();
                byte[] all = new byte[text.length + 1];
                all[0] = (byte) c.charset();
                System.arraycopy(text, 0, all, 1, text.length);
                primitive(out, 7, false, all);
            }
            case BACnetValue.BitString b -> {
                byte[] bits = new byte[1 + (b.length() + 7) / 8];
                bits[0] = (byte) (bits.length * 8 - 8 - b.length());
                for (int i = 0; i < b.length(); i++) {
                    bits[1 + i / 8] |= (byte) (b.get(i) ? 0x80 >> i % 8 : 0);
                }
                primitive(out, 8, false, bits);
            }
            case BACnetValue.Enumerated e -> primitive(out, 9, false, number(e.value(), false));
            case BACnetValue.Date d -> primitive(out, 10, false, new byte[] {
                    (byte) (d.year() < 0 ? 0xFF : d.year() - 1900), (byte) d.month(), (byte) d.day(),
                    (byte) d.dayOfWeek()});
            case BACnetValue.Time t -> primitive(out, 11, false, new byte[] {(byte) t.hour(), (byte) t.minute(),
                    (byte) t.second(), (byte) t.hundredths()});
            case BACnetValue.Context c -> primitive(out, c.tagNumber(), true, c.content());
            case BACnetValue.Constructed c -> {
                out.write(c.tagNumber() << 4 | 0x0E);
                c.values().forEach(v -> write(out, v));
                out.write(c.tagNumber() << 4 | 0x0F);
            }
            case BACnetValue.ValueList l -> l.values().forEach(v -> write(out, v));
            default -> throw new IllegalArgumentException("not a value of a token: " + value.getClass().getSimpleName());
        }
    }

    /** A tag (0 to 14: a token has no other), the length and the content. */
    private static void primitive(ByteArrayOutputStream out, int tag, boolean context, byte[] content) {
        int first = tag << 4 | (context ? 0x08 : 0);
        int n = content.length;
        if (n < 5) {
            out.write(first | n);
        } else {
            out.write(first | 5);
            if (n < 254) {
                out.write(n);
            } else if (n < 65_536) {
                out.write(254);
                out.write(n >> 8);
                out.write(n);
            } else {
                out.write(255);
                for (int shift = 24; shift >= 0; shift -= 8) {
                    out.write(n >> shift);
                }
            }
        }
        out.writeBytes(content);
    }

    /** The shortest form of a number. */
    private static byte[] number(long value, boolean signed) {
        int n = 1;
        while (n < 8 && (signed ? value >> 8 * n - 1 != 0 && value >> 8 * n - 1 != -1 : value >>> 8 * n != 0)) {
            n++;
        }
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) (value >> 8 * (n - 1 - i));
        }
        return out;
    }
}
