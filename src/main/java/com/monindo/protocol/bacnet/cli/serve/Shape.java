package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.config.Yaml.YamlValue;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.util.List;
import java.util.Optional;

/**
 * The type of an object of {@code serve}, and the texts that its values may use.
 *
 * @param id the object
 * @param analog an analog input, output or value
 * @param binary a binary input, output or value
 * @param multi a multi-state input, output or value
 * @param states the state texts of a multi-state object
 * @param activeText the Active_Text of a binary object
 * @param inactiveText the Inactive_Text of a binary object
 */
record Shape(ObjectIdentifier id, boolean analog, boolean binary, boolean multi, List<String> states,
        Optional<String> activeText, Optional<String> inactiveText) {

    Shape {
        states = List.copyOf(states);
    }

    /** The shape of an object of the configuration. */
    static Shape of(ServeConfig.Point p) {
        return new Shape(p.id(), p.analog(), p.binary(), p.multiState(), p.states(), p.activeText(),
                p.inactiveText());
    }

    /**
     * A value of the file for this object: a number for an analog object, {@code active} or {@code inactive} (or the
     * texts) for a binary object, a state number or a state text for a multi-state object.
     */
    BACnetValue value(YamlValue at, String text) {
        return PointValues.of(this, text).orElseThrow(() -> at.error(id + ": '" + Text.escape(text) + "' is not a "
                + "value of this object: " + (analog ? "give a number" : binary ? "give active or inactive"
                : "give a state number from 1 to " + states.size() + " or a state text")));
    }
}
