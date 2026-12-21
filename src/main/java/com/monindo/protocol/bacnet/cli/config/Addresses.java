package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IP addresses and ports as the user writes them: {@code 192.0.2.30}, {@code 192.0.2.30:47809},
 * {@code [2001:db8::1]:47808} or {@code 2001:db8::1}. Literal addresses are read without a name lookup.
 */
public final class Addresses {

    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    private static final Pattern IPV4_PORT = Pattern.compile("([0-9]{1,3}(?:\\.[0-9]{1,3}){3})(?::([0-9]{1,5}))?");
    private static final Pattern IPV6_PORT = Pattern.compile("\\[([0-9A-Fa-f:.%]+)](?::([0-9]{1,5}))?");
    private static final Pattern HOST_PORT = Pattern.compile("([A-Za-z0-9.-]{1,253})(?::([0-9]{1,5}))?");

    private Addresses() {
    }

    /**
     * A literal IP address.
     *
     * @param text the address, IPv4 or IPv6, without a port
     * @param what the option or key, for the message
     * @return the address
     * @throws CliException with {@link ExitCode#USAGE} if the text is not a literal address
     */
    public static InetAddress literal(String text, String what) {
        String t = text.strip();
        boolean v6 = t.contains(":") && t.matches("[0-9A-Fa-f:.%]+");
        if (!IPV4.matcher(t).matches() && !v6) {
            throw new CliException(ExitCode.USAGE, what + ": '" + Text.escape(text) + "' is not an IP address");
        }
        try {
            return InetAddress.getByName(t);
        } catch (UnknownHostException e) {
            throw new CliException(ExitCode.USAGE, what + ": '" + Text.escape(text) + "' is not an IP address");
        }
    }

    /**
     * A literal IP address with an optional port.
     *
     * @param text {@code a.b.c.d[:port]} or {@code [v6][:port]}, or a bare IPv6 address
     * @param what the option or key, for the message
     * @return the address and its port, if one is given
     * @throws CliException with {@link ExitCode#USAGE} if the text is not an address and a port
     */
    public static HostPort literalWithPort(String text, String what) {
        String t = text.strip();
        Matcher m4 = IPV4_PORT.matcher(t);
        if (m4.matches()) {
            return new HostPort(literal(m4.group(1), what), port(m4.group(2), what));
        }
        Matcher m6 = IPV6_PORT.matcher(t);
        if (m6.matches()) {
            return new HostPort(literal(m6.group(1), what), port(m6.group(2), what));
        }
        return new HostPort(literal(t, what), OptionalInt.empty());
    }

    /**
     * A host name or address with an optional port, such as a BBMD. A name is looked up.
     *
     * @param text {@code host[:port]} or {@code [v6][:port]}
     * @param defaultPort the port when none is given
     * @param what the option or key, for the message
     * @return the socket address
     * @throws CliException with {@link ExitCode#USAGE} if the text is not valid or the name does not resolve
     */
    public static InetSocketAddress socket(String text, int defaultPort, String what) {
        String t = text.strip();
        if (IPV4_PORT.matcher(t).matches() || IPV6_PORT.matcher(t).matches()) {
            HostPort hp = literalWithPort(t, what);
            return new InetSocketAddress(hp.address(), hp.port().orElse(defaultPort));
        }
        Matcher m = HOST_PORT.matcher(t);
        if (!m.matches()) {
            throw new CliException(ExitCode.USAGE, what + ": '" + Text.escape(text) + "' is not host[:port]");
        }
        try {
            return new InetSocketAddress(InetAddress.getByName(m.group(1)), port(m.group(2), what).orElse(defaultPort));
        } catch (UnknownHostException e) {
            throw new CliException(ExitCode.USAGE, what + ": the name '" + Text.escape(m.group(1))
                    + "' does not resolve");
        }
    }

    private static OptionalInt port(String text, String what) {
        if (text == null) {
            return OptionalInt.empty();
        }
        int p = Integer.parseInt(text);
        if (p > 65_535) {
            throw new CliException(ExitCode.USAGE, what + ": the port must be 0 to 65535");
        }
        return OptionalInt.of(p);
    }

    /**
     * An address and an optional port.
     *
     * @param address the address; the record keeps a copy
     * @param port the port, if one was given
     */
    public record HostPort(InetAddress address, OptionalInt port) {

        /** Copies the address. */
        public HostPort {
            address = copy(address);
        }

        /**
         * The address.
         *
         * @return a copy of the address
         */
        @Override
        public InetAddress address() {
            return copy(address);
        }
    }

    /**
     * A copy of an address, with its IPv6 scope.
     *
     * @param a the address
     * @return a new instance with the same bytes, and no host name
     */
    static InetAddress copy(InetAddress a) {
        try {
            if (a instanceof Inet6Address v6 && v6.getScopeId() != 0) {
                return Inet6Address.getByAddress(null, v6.getAddress(), v6.getScopeId());
            }
            return InetAddress.getByAddress(a.getAddress());
        } catch (UnknownHostException e) {
            throw new IllegalStateException("an address of 4 or 16 bytes was refused", e);
        }
    }
}
