package com.monindo.protocol.bacnet.cli.output;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.Properties;

/**
 * The names of the standard values of some enumerations, for tables: engineering units, reliability, event state,
 * binary present value, polarity, device status. The libraries hold these values as numbers. The names come from a
 * resource that a test writes again from the registry of the standard.
 */
public final class Names {

    /** The resource of the names. */
    public static final String RESOURCE = "enumerations.properties";

    /** The enumerations that the resource holds, by their key prefix. */
    public enum Kind {
        /** BACnetEngineeringUnits. */
        UNITS("units"),
        /** BACnetReliability. */
        RELIABILITY("reliability"),
        /** BACnetEventState. */
        EVENT_STATE("event-state"),
        /** BACnetBinaryPV. */
        BINARY_PV("binary-pv"),
        /** BACnetPolarity. */
        POLARITY("polarity"),
        /** BACnetDeviceStatus. */
        DEVICE_STATUS("device-status"),
        /** BACnetServicesSupported: the bit of each service in Protocol_Services_Supported. */
        SERVICES("service"),
        /** BACnetBackupState. */
        BACKUP_STATE("backup-state"),
        /** BACnetLifeSafetyOperation. */
        LIFE_SAFETY_OPERATION("life-safety-operation");

        private final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }

        /** The key prefix in the resource. */
        public String prefix() {
            return prefix;
        }
    }

    private static final Properties NAMES = load();

    private Names() {
    }

    private static Properties load() {
        Properties p = new Properties();
        try (InputStream in = Names.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("the resource " + RESOURCE + " is missing from the CLI");
            }
            p.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return p;
    }

    /**
     * The name of a value.
     *
     * @param kind the enumeration
     * @param value the number
     * @return the name of the standard, or empty for a value without a name
     */
    public static Optional<String> of(Kind kind, long value) {
        return Optional.ofNullable(NAMES.getProperty(kind.prefix() + "." + value));
    }

    /**
     * The number of a name.
     *
     * @param kind the enumeration
     * @param name the name, such as {@code degrees-celsius}
     * @return the number, or empty if no value has this name
     */
    public static Optional<Long> value(Kind kind, String name) {
        String prefix = kind.prefix() + ".";
        for (String key : NAMES.stringPropertyNames()) {
            if (key.startsWith(prefix) && NAMES.getProperty(key).equals(name)) {
                return Optional.of(Long.parseLong(key.substring(prefix.length())));
            }
        }
        return Optional.empty();
    }
}
