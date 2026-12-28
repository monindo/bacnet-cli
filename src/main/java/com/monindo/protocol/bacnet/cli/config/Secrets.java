package com.monindo.protocol.bacnet.cli.config;

import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.ExitCode;
import com.monindo.protocol.bacnet.cli.Host;
import com.monindo.protocol.bacnet.cli.config.SiteProfile.SecretReference;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

/**
 * Reads a secret from where a reference says: a file, an environment variable or a prompt on the terminal. A secret
 * never comes from a command-line argument, and no message of this class holds it. The caller clears the array after
 * use.
 */
public final class Secrets {

    /** The most characters of a secret. */
    public static final int MAX_CHARS = 256;
    /** The most octets read from a secret file. */
    static final int MAX_FILE_BYTES = 1024;

    private Secrets() {
    }

    /**
     * Reads a secret.
     *
     * @param ref where the secret comes from
     * @param host the computer: environment, working directory, terminal
     * @param what what the secret is, for the prompt and the messages: {@code the password of device 1001}
     * @return the secret: not empty, at most {@value #MAX_CHARS} characters, without the line end of a file
     * @throws CliException with {@link ExitCode#USAGE} when the secret cannot be read or is not valid
     */
    public static char[] read(SecretReference ref, Host host, String what) {
        char[] secret = switch (ref) {
            case SecretReference.FromFile f -> file(host.secretsDirectory().resolve(f.path()), what);
            case SecretReference.FromEnv e -> host.env(e.name()).map(String::toCharArray)
                    .orElseThrow(() -> new CliException(ExitCode.USAGE, what + ": the environment variable " + e.name()
                            + " is not set"));
            case SecretReference.FromPrompt p -> host.confirmer().password(what)
                    .orElseThrow(() -> new CliException(ExitCode.USAGE, what + ": no terminal can ask for it; give it "
                            + "in a file or an environment variable"));
        };
        if (secret.length == 0 || secret.length > MAX_CHARS) {
            Arrays.fill(secret, '\0');
            throw new CliException(ExitCode.USAGE, what + ": expected 1 to " + MAX_CHARS + " characters");
        }
        return secret;
    }

    /**
     * Reads a secret for a program that runs without a person: from a file or an environment variable.
     *
     * @param ref where the secret comes from
     * @param environment the environment variables
     * @param what what the secret is, for the messages
     * @param max the most characters
     * @return the secret, 1 to {@code max} characters
     * @throws CliException with {@link ExitCode#USAGE} when the secret cannot be read, is not valid, or needs a prompt
     */
    public static char[] unattended(SecretReference ref, Map<String, String> environment, String what, int max) {
        char[] secret = switch (ref) {
            case SecretReference.FromFile f -> file(Path.of(f.path()), what);
            case SecretReference.FromEnv e -> Optional.ofNullable(environment.get(e.name())).map(String::toCharArray)
                    .orElseThrow(() -> new CliException(ExitCode.USAGE, what + ": the environment variable " + e.name()
                            + " is not set"));
            case SecretReference.FromPrompt p -> throw new CliException(ExitCode.USAGE, what + ": no person can give "
                    + "it; give it in a file or an environment variable");
        };
        if (secret.length == 0 || secret.length > max) {
            Arrays.fill(secret, '\0');
            throw new CliException(ExitCode.USAGE, what + ": expected 1 to " + max + " characters");
        }
        return secret;
    }

    private static char[] file(Path path, String what) {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new CliException(ExitCode.USAGE, what + ": " + path + " is not a regular file");
        }
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = in.readNBytes(MAX_FILE_BYTES + 1);
        } catch (IOException e) {
            throw new CliException(ExitCode.USAGE, what + ": " + path + " cannot be read");
        }
        try {
            if (bytes.length > MAX_FILE_BYTES) {
                throw new CliException(ExitCode.USAGE, what + ": " + path + " is larger than " + MAX_FILE_BYTES
                        + " octets");
            }
            int end = bytes.length;
            if (end > 0 && bytes[end - 1] == '\n') {
                end--;
                if (end > 0 && bytes[end - 1] == '\r') {
                    end--;
                }
            }
            CharBuffer chars;
            try {
                chars = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, end));
            } catch (CharacterCodingException e) {
                throw new CliException(ExitCode.USAGE, what + ": " + path + " is not UTF-8 text");
            }
            char[] out = new char[chars.remaining()];
            chars.get(out);
            if (chars.hasArray()) {
                Arrays.fill(chars.array(), '\0');
            }
            return out;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * The reference of a device in a profile: the key of the device, else {@code default}.
     *
     * @param profile the site profile
     * @param keys the keys of the device, in order: its alias, its instance
     * @return the reference, or empty when the profile has none for the device
     */
    public static Optional<SecretReference> forDevice(SiteProfile profile, String... keys) {
        for (String k : keys) {
            if (k != null && profile.passwords().containsKey(k)) {
                return Optional.of(profile.passwords().get(k));
            }
        }
        return Optional.ofNullable(profile.passwords().get("default"));
    }
}
