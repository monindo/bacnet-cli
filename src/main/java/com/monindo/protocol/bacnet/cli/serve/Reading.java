package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import java.util.Objects;
import java.util.Optional;

/**
 * What one run of a source gave: a value, with the Reliability that goes with it, or a failure. A failure keeps the
 * last good value of the object and sets its Reliability.
 *
 * @param value the value; empty for a failure
 * @param reliability the BACnetReliability: 0 (no-fault-detected) for a good value
 * @param why the cause of a failure, or of a Reliability that the source gave; empty for a good value
 */
record Reading(Optional<BACnetValue> value, int reliability, String why) {

    /** BACnetReliability no-fault-detected. */
    static final int NO_FAULT = 0;
    /** BACnetReliability over-range. */
    static final int OVER_RANGE = 2;
    /** BACnetReliability under-range. */
    static final int UNDER_RANGE = 3;
    /** BACnetReliability unreliable-other. */
    static final int UNRELIABLE_OTHER = 7;
    /** BACnetReliability communication-failure. */
    static final int COMMUNICATION_FAILURE = 12;

    Reading {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(why, "why");
    }

    /** A good value. */
    static Reading of(BACnetValue value) {
        return new Reading(Optional.of(value), NO_FAULT, "");
    }

    /** A value with the Reliability that the source gave. */
    static Reading of(BACnetValue value, int reliability, String why) {
        return new Reading(Optional.of(value), reliability, reliability == NO_FAULT ? "" : why);
    }

    /** A failure: the last value stays. */
    static Reading failure(int reliability, String why) {
        return new Reading(Optional.empty(), reliability, why);
    }

    /** Whether the run gave no value. */
    boolean failed() {
        return value.isEmpty();
    }
}
