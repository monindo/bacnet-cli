package com.monindo.protocol.bacnet.cli.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The YAML text of a site profile that {@code site add} writes. Every text value is a double-quoted YAML scalar, with
 * its control characters escaped, so that no value can add a key. Immutable.
 *
 * @param name the name of the profile
 * @param network the network section
 * @param foreignDevice the foreign-device section
 * @param secureConnect the BACnet/SC section; its paths are absolute
 * @param timeout the APDU timeout
 * @param retries the retries
 * @param readOnly whether the profile refuses every change
 * @param defaultPriority the write priority when {@code --priority} is not given
 */
public record ProfileText(String name, Optional<SiteProfile.Network> network,
        Optional<SiteProfile.ForeignDeviceSettings> foreignDevice, Optional<SiteProfile.ScSettings> secureConnect,
        Optional<Duration> timeout, OptionalInt retries, boolean readOnly, OptionalInt defaultPriority) {

    /**
     * The BACnet/SC settings of a {@code --sc-profile} file, with absolute paths and a device UUID.
     *
     * @param sc the settings of the file
     * @param base the directory of the file: relative paths of the file are relative to it
     * @return the settings, with a new random device UUID when the file has none
     */
    public static SiteProfile.ScSettings absolute(SiteProfile.ScSettings sc, Path base) {
        return new SiteProfile.ScSettings(sc.hubs(), base.resolve(sc.certificate()).toString(),
                base.resolve(sc.key()).toString(), sc.ca().stream().map(c -> base.resolve(c).toString()).toList(),
                Optional.of(sc.deviceUuid().orElseGet(UUID::randomUUID)));
    }

    /** The YAML text. */
    public String text() {
        StringBuilder b = new StringBuilder("# Site profile '").append(name)
                .append("', written by 'bacnet site add'. Edit it as needed.\n");
        network.ifPresent(n -> {
            b.append("network:\n");
            n.bind().ifPresent(v -> b.append("  bind: ").append(quote(v)).append('\n'));
            n.port().ifPresent(v -> b.append("  port: ").append(v).append('\n'));
            n.broadcast().ifPresent(v -> b.append("  broadcast: ").append(quote(v)).append('\n'));
            n.multicast().ifPresent(v -> b.append("  multicast: ").append(quote(v)).append('\n'));
        });
        foreignDevice.ifPresent(f -> b.append("foreign-device:\n  bbmd: ").append(quote(f.bbmd()))
                .append("\n  ttl: ").append(f.ttl()).append('\n'));
        secureConnect.ifPresent(s -> {
            b.append("secure-connect:\n  hubs: ").append(list(s.hubs())).append('\n');
            b.append("  certificate: ").append(quote(s.certificate())).append('\n');
            b.append("  key: { file: ").append(quote(s.key())).append(" }\n");
            b.append("  ca: ").append(list(s.ca())).append('\n');
            s.deviceUuid().ifPresent(u -> b.append("  device-uuid: ").append(quote(u.toString())).append('\n'));
        });
        if (timeout.isPresent() || retries.isPresent()) {
            b.append("timeouts:\n");
            timeout.ifPresent(t -> b.append("  apdu: ").append(quote(Durations.format(t))).append('\n'));
            retries.ifPresent(r -> b.append("  retries: ").append(r).append('\n'));
        }
        if (readOnly) {
            b.append("read-only: true          # only an edit of this file removes it\n");
        }
        defaultPriority.ifPresent(p -> b.append("default-priority: ").append(p).append('\n'));
        return b.toString();
    }

    private static String list(List<String> values) {
        return "[" + String.join(", ", values.stream().map(ProfileText::quote).toList()) + "]";
    }

    /**
     * A text as a double-quoted YAML scalar: quotes, backslashes, control characters, line and paragraph separators
     * and lone surrogates are escaped.
     *
     * @param text the text
     * @return the scalar, with its quotes
     */
    public static String quote(String text) {
        StringBuilder b = new StringBuilder("\"");
        text.codePoints().forEach(cp -> {
            if (cp == '"' || cp == '\\') {
                b.append('\\').appendCodePoint(cp);
            } else if (cp < 0x20 || cp >= 0x7f && cp <= 0x9f || cp == 0x2028 || cp == 0x2029 || cp == 0xfeff) {
                b.append(String.format(java.util.Locale.ROOT, "\\u%04x", cp));
            } else if (Character.isSurrogate((char) cp) && cp <= 0xffff) {
                b.append("\\ufffd");
            } else {
                b.appendCodePoint(cp);
            }
        });
        return b.append('"').toString();
    }
}
