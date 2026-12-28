package com.monindo.protocol.bacnet.cli.resolve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.type.Address;
import com.monindo.protocol.bacnet.type.Recipient;
import java.util.HexFormat;
import java.util.Optional;

/** The recipients of notifications as the user writes them. No name is looked up. */
public final class Recipients {

    /** The forms that {@link #parse} takes, for the messages. */
    public static final String FORMS = "device:INSTANCE, an IPv4 address with an optional port (192.0.2.10 or "
            + "192.0.2.10:47808), or net:NETWORK:MAC for an address on another network (net:5:0a, the MAC in "
            + "hexadecimal)";

    private static final int DEFAULT_PORT = 47_808;

    private Recipients() {
    }

    /**
     * Reads a recipient.
     *
     * @param text the text
     * @return the recipient, or empty when the text is none of the {@link #FORMS}
     */
    public static Optional<Recipient> parse(String text) {
        String s = Ascii.lower(text.strip());
        if (s.startsWith("device:")) {
            return number(s.substring("device:".length()), 0, 4_194_302).map(n -> new Recipient.OfDevice(
                    new ObjectIdentifier(ObjectType.DEVICE, n)));
        }
        if (s.startsWith("net:")) {
            String[] parts = s.split(":", -1);
            if (parts.length != 3 || !parts[2].matches("([0-9a-f]{2}){1,7}")) {
                return Optional.empty();
            }
            return number(parts[1], 1, 65_534).map(n -> new Recipient.OfAddress(new Address(n,
                    new BACnetValue.OctetString(HexFormat.of().parseHex(parts[2])))));
        }
        int colon = s.indexOf(':');
        String[] parts = (colon < 0 ? s : s.substring(0, colon)).split("\\.", -1);
        Optional<Integer> port = colon < 0 ? Optional.of(DEFAULT_PORT) : number(s.substring(colon + 1), 1, 65_535);
        if (parts.length != 4 || port.isEmpty()) {
            return Optional.empty();
        }
        byte[] mac = new byte[6];
        for (int i = 0; i < 4; i++) {
            Optional<Integer> octet = number(parts[i], 0, 255);
            if (octet.isEmpty()) {
                return Optional.empty();
            }
            mac[i] = octet.get().byteValue();
        }
        mac[4] = (byte) (port.get() >> 8);
        mac[5] = port.get().byteValue();
        return Optional.of(new Recipient.OfAddress(new Address(0, new BACnetValue.OctetString(mac))));
    }

    private static Optional<Integer> number(String text, int min, int max) {
        if (!text.matches("[0-9]{1,7}")) {
            return Optional.empty();
        }
        int n = Integer.parseInt(text);
        return n >= min && n <= max ? Optional.of(n) : Optional.empty();
    }

    /**
     * Whether a recipient is a broadcast or a multicast address.
     *
     * @param r the recipient
     * @return whether its notifications go to many hosts
     */
    public static boolean isBroadcast(Recipient r) {
        if (!(r instanceof Recipient.OfAddress a)) {
            return false;
        }
        byte[] mac = a.value().macAddress().octets();
        if (mac.length == 0) {
            return true;
        }
        if (a.value().networkNumber() != 0 || mac.length != 6) {
            return false;
        }
        int first = mac[0] & 0xFF;
        boolean all = (mac[0] & mac[1] & mac[2] & mac[3] & 0xFF) == 0xFF;
        return all || first >= 224 && first <= 239;
    }

    /**
     * A recipient as text.
     *
     * @param r the recipient
     * @return {@code device:1001}, {@code 192.0.2.10:47808}, {@code net 5 mac 0a} or {@code unknown}
     */
    public static String text(Recipient r) {
        return Values.recipient(r);
    }
}
