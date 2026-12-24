package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.math.BigInteger;
import java.net.InetAddress;
import java.util.List;

/** A block of IP addresses that an allow-list names: one address, or a network such as {@code 192.0.2.0/24}. */
public final class IpNetwork {

    private final int octets;
    private final int hostBits;
    private final BigInteger network;

    private IpNetwork(InetAddress address, int prefix) {
        byte[] a = address.getAddress();
        octets = a.length;
        hostBits = a.length * 8 - prefix;
        network = new BigInteger(1, a).shiftRight(hostBits);
    }

    /**
     * Reads the values of a repeatable option. A name is never looked up.
     *
     * @param values addresses, or networks with a prefix length
     * @param option the option, for the message
     * @return the networks
     * @throws CliException with {@link ExitCode#USAGE} for another text, or for too many values
     */
    public static List<IpNetwork> option(List<String> values, String option) {
        if (values.size() > Limits.MAX_METRICS_READERS) {
            throw new CliException(ExitCode.USAGE, option + ": at most " + Limits.MAX_METRICS_READERS + " addresses");
        }
        return values.stream().map(v -> parse(v, option)).toList();
    }

    private static IpNetwork parse(String text, String option) {
        int slash = text.indexOf('/');
        InetAddress address = Addresses.literal(slash < 0 ? text : text.substring(0, slash), option);
        int bits = address.getAddress().length * 8;
        if (slash < 0) {
            return new IpNetwork(address, bits);
        }
        String prefix = text.substring(slash + 1);
        if (!prefix.matches("[0-9]{1,3}") || Integer.parseInt(prefix) > bits) {
            throw new CliException(ExitCode.USAGE, option + ": '" + Text.escape(text) + "' is not a network, such as "
                    + "192.0.2.0/24");
        }
        return new IpNetwork(address, Integer.parseInt(prefix));
    }

    /**
     * Whether an address is in the block. An IPv4 block never holds an IPv6 address.
     *
     * @param address the address
     */
    public boolean contains(InetAddress address) {
        byte[] a = address.getAddress();
        return a.length == octets && new BigInteger(1, a).shiftRight(hostBits).equals(network);
    }
}
