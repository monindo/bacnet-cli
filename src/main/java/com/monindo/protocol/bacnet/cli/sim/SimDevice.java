package com.monindo.protocol.bacnet.cli.sim;

import com.monindo.protocol.bacnet.server.EdeDevice;
import com.monindo.protocol.bacnet.server.EdeImportIssue;
import com.monindo.protocol.bacnet.server.LocalObject;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One device to simulate, from an EDE set or from a snapshot. Immutable.
 *
 * @param instance the device instance
 * @param name the device name, if the source gives one
 * @param description the Description of the Device object, if the source gives one
 * @param model the Model_Name of the Device object
 * @param objects the objects
 * @param issues what the source has that the simulation does not keep, one line each, without the {@code issue: }
 *        prefix; text of the source is escaped
 */
public record SimDevice(int instance, Optional<String> name, Optional<String> description, String model,
        List<LocalObject> objects, List<String> issues) {

    /** Copies the lists. */
    public SimDevice {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(model, "model");
        objects = List.copyOf(objects);
        issues = List.copyOf(issues);
    }

    /**
     * A device of an EDE set.
     *
     * @param d the device, imported
     * @return the device to simulate
     */
    public static SimDevice of(EdeDevice d) {
        return new SimDevice(d.instance(), d.name(), d.description(), SimSettings.MODEL_NAME, d.objects(),
                d.issues().stream().map(EdeImportIssue::toString).toList());
    }
}
