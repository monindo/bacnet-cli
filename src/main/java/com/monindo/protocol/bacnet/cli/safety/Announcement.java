package com.monindo.protocol.bacnet.cli.safety;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One request that changes devices and names no device instance: a broadcast, or a change of the tables of a BBMD. It
 * never holds a secret.
 *
 * @param target who receives it, for the audit trail and the JSON output: {@link #EVERY_DEVICE}, or the address of the
 *        BBMD
 * @param address the address that it goes to; empty for a broadcast
 * @param service the name of the BACnet service, in lower case with hyphens: {@code write-group}
 * @param fields the parameters of the request, for the dry run and the audit trail: values of the JSON writer of the
 *        CLI
 * @param summary what the request does and to whom, in a few words, for the confirmation
 */
public record Announcement(String target, Optional<BACnetAddress> address, String service, Map<String, Object> fields,
        String summary) implements Request {

    /** The target of a broadcast. */
    public static final String EVERY_DEVICE = "every device";

    /**
     * Copies the fields.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public Announcement {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(service, "service");
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        Objects.requireNonNull(summary, "summary");
    }
}
