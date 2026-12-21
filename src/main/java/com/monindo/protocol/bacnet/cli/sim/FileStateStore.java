package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.CliException;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SecureFiles;
import com.monindo.protocol.bacnet.cli.json.Json;
import com.monindo.protocol.bacnet.cli.json.JsonException;
import com.monindo.protocol.bacnet.cli.json.JsonReader;
import com.monindo.protocol.bacnet.cli.output.Values;
import com.monindo.protocol.bacnet.cli.resolve.ObjectNames;
import com.monindo.protocol.bacnet.server.StateBatch;
import com.monindo.protocol.bacnet.server.StateStore;
import com.monindo.protocol.bacnet.server.StoredState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the stored states of one simulated device in one JSON file, {@code <instance>.state.json}, schema
 * {@value #SCHEMA}. A commit writes a new file with mode 0600, forces it to the disk, then moves it over the old one:
 * the file holds the states before or after a batch, never a part.
 *
 * <p>The file is bounded: at most {@link Limits#SIM_STATE_BYTES} bytes and {@link Limits#SIM_STATES} states. A larger
 * file is refused at load; a commit that would pass a bound applies nothing. The file is not encrypted and not
 * authenticated: whoever can change it commands the points of the device at its next start. Thread-safe.
 */
public final class FileStateStore implements StateStore {

    /** The schema of the file. */
    public static final String SCHEMA = "bacnet-cli/sim-state/1";

    private static final JsonReader.Limits JSON = new JsonReader.Limits(Limits.SIM_STATE_BYTES, 8,
            4 * Limits.SIM_STATES + 16, Limits.SIM_STATE_BYTES);

    private final int instance;
    private final Path file;
    private final Map<ObjectIdentifier, byte[]> states = new LinkedHashMap<>();

    /**
     * Makes the store of one device.
     *
     * @param directory the directory of the state files
     * @param instance the device instance, which names the file
     */
    public FileStateStore(Path directory, int instance) {
        this.instance = instance;
        this.file = directory.resolve(instance + ".state.json");
    }

    /**
     * The file of the store.
     *
     * @return {@code <directory>/<instance>.state.json}
     */
    public Path file() {
        return file;
    }

    @Override
    public synchronized List<StoredState> load() throws IOException {
        states.clear();
        String text;
        try {
            text = SecureFiles.read(file, Limits.SIM_STATE_BYTES);
        } catch (NoSuchFileException e) {
            return List.of();
        }
        states.putAll(decode(text));
        List<StoredState> result = new ArrayList<>();
        states.forEach((object, state) -> result.add(new StoredState(object, state)));
        return result;
    }

    @Override
    public synchronized void commit(StateBatch batch) throws IOException {
        Map<ObjectIdentifier, byte[]> next = new LinkedHashMap<>(states);
        batch.removes().forEach(next::remove);
        for (StoredState s : batch.saves()) {
            next.put(s.object(), s.state());
        }
        if (next.size() > Limits.SIM_STATES) {
            throw new IOException("more than " + Limits.SIM_STATES + " states");
        }
        String text = encode(next);
        if (text.length() > Limits.SIM_STATE_BYTES) {
            throw new IOException("the states need more than " + Limits.SIM_STATE_BYTES + " bytes");
        }
        SecureFiles.write(file, text);
        states.clear();
        states.putAll(next);
    }

    @Override
    public synchronized void erase() throws IOException {
        states.clear();
        Files.deleteIfExists(file);
    }

    private String encode(Map<ObjectIdentifier, byte[]> content) {
        List<Object> list = new ArrayList<>();
        Base64.Encoder base64 = Base64.getEncoder();
        content.forEach((object, state) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object", Values.object(object));
            m.put("state", base64.encodeToString(state));
            list.add(m);
        });
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        doc.put("device", instance);
        doc.put("states", list);
        return Json.write(doc, false) + "\n";
    }

    private Map<ObjectIdentifier, byte[]> decode(String text) throws IOException {
        Map<ObjectIdentifier, byte[]> result = new LinkedHashMap<>();
        try {
            Map<String, Object> doc = JsonReader.readObject(text, JSON);
            if (!SCHEMA.equals(doc.get("schema")) || !Long.valueOf(instance).equals(doc.get("device"))
                    || !(doc.get("states") instanceof List<?> list)) {
                throw damaged("is not the state file of device " + instance);
            }
            if (list.size() > Limits.SIM_STATES) {
                throw damaged("holds more than " + Limits.SIM_STATES + " states");
            }
            Base64.Decoder base64 = Base64.getDecoder();
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || !(m.get("object") instanceof String object)
                        || !(m.get("state") instanceof String state)) {
                    throw damaged("holds a state without its object or its value");
                }
                if (result.put(ObjectNames.identifier(object), base64.decode(state)) != null) {
                    throw damaged("holds an object twice");
                }
            }
        } catch (JsonException | IllegalArgumentException | CliException e) {
            throw damaged("is not valid: " + e.getMessage());
        }
        return result;
    }

    private IOException damaged(String reason) {
        return new IOException("state file " + file.getFileName() + " " + reason);
    }
}
