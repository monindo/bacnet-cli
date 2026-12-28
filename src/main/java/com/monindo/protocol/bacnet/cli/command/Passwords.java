package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.config.Secrets;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import java.util.Arrays;
import java.util.Optional;

/**
 * The password of a device for DeviceCommunicationControl and ReinitializeDevice. It never comes from the command
 * line. In this order: the {@code passwords} section of the site profile (the key of the device, then
 * {@code default}); the environment variable {@value #ENV}; a prompt on the terminal, where an empty answer sends no
 * password; else no password.
 */
final class Passwords {

    /** The environment variable of the password. */
    static final String ENV = "BACNET_DEVICE_PASSWORD";
    /** The longest password of the standard. */
    static final int MAX = 20;

    private Passwords() {
    }

    /** Gives the password of a device for one request. */
    @FunctionalInterface
    interface Source {
        /**
         * The password.
         *
         * @return a new array, which the caller clears, or {@code null} for no password
         */
        char[] read();
    }

    /**
     * Where the password comes from, before the request is sent: the profile or the environment.
     *
     * @param context the run
     * @param input the device as the user gave it, an alias of the profile
     * @param device the device
     * @return the reference, or empty for a prompt on a terminal, else no password
     */
    static Optional<SecretReference> reference(Context context, String input, DeviceIdentifier device) {
        Optional<SecretReference> fromProfile = context.session().profile().flatMap(p -> Secrets.forDevice(p, input,
                Integer.toString(device.instance())));
        if (fromProfile.isPresent()) {
            return fromProfile;
        }
        return context.host().env(ENV).map(v -> new SecretReference.FromEnv(ENV));
    }

    /**
     * Reads the password, when the request is sent. The caller clears the array after use.
     *
     * @param context the run
     * @param ref where it comes from, or empty
     * @param device the device, for the messages
     * @return the password, 1 to 20 characters, or {@code null} for no password
     * @throws CliException with {@link ExitCode#USAGE} when it cannot be read or is longer than 20 characters
     */
    static char[] read(Context context, Optional<SecretReference> ref, DeviceIdentifier device) {
        String what = "the password of device " + device.instance();
        char[] password;
        if (ref.isPresent()) {
            password = Secrets.read(ref.get(), context.host(), what);
        } else {
            password = context.host().confirmer().password(what + " (Enter for none)").orElse(null);
            if (password != null && password.length == 0) {
                password = null;
            }
        }
        if (password != null && password.length > MAX) {
            Arrays.fill(password, '\0');
            throw new CliException(ExitCode.USAGE, what + " is longer than " + MAX + " characters");
        }
        return password;
    }

    /** Where the password comes from, for the dry run and the audit trail: never the password. */
    static String source(Optional<SecretReference> ref) {
        return ref.map(r -> switch (r) {
            case SecretReference.FromFile f -> "file";
            case SecretReference.FromEnv e -> "environment";
            case SecretReference.FromPrompt p -> "prompt";
        }).orElse("prompt on a terminal, else none");
    }
}
