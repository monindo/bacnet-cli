package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.type.Destination;
import com.monindo.protocol.bacnet.type.StatusFlags;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * What an object of {@code serve} has to do with events: the alarm of a point, or the settings of an object that
 * exists for events. Immutable.
 */
public sealed interface EventSpec {

    /**
     * How an object reports its events.
     *
     * @param notificationClass the instance of a Notification Class object of the same device
     * @param event whether Notify_Type is event; else it is alarm
     * @param transitions the transitions that are sent
     * @param delay how long the condition must hold
     * @param delayNormal how long the return to normal must hold; empty: {@code delay}
     */
    record Reporting(int notificationClass, boolean event, EventTransitions transitions, Duration delay,
            Optional<Duration> delayNormal) {
    }

    /** The condition that makes an event. */
    sealed interface Rule {
    }

    /**
     * A value above a limit or below another one.
     *
     * @param high the high limit
     * @param low the low limit; at least one of the two is present
     * @param deadband how far the value must come back
     * @param setpoint an analog object: the limits are then distances from its value; only for an Event Enrollment
     */
    record Limits(Optional<Float> high, Optional<Float> low, float deadband, Optional<ObjectIdentifier> setpoint)
            implements Rule {
    }

    /**
     * A state of a binary or a multi-state object.
     *
     * @param alarm the states that are an alarm
     * @param fault the states that are a fault; only for a multi-state point
     */
    record States(List<BACnetValue> alarm, List<BACnetValue> fault) implements Rule {
        /** Copies the lists. */
        public States {
            alarm = List.copyOf(alarm);
            fault = List.copyOf(fault);
        }
    }

    /**
     * A command that the equipment does not follow.
     *
     * @param object the object whose Present_Value is the state of the equipment
     */
    record Feedback(ObjectIdentifier object) implements Rule {
    }

    /**
     * An analog value that moved.
     *
     * @param increment how far, from the value of the last event
     */
    record Change(float increment) implements Rule {
    }

    /**
     * A status flag that is set.
     *
     * @param flags the flags to look at
     */
    record Flags(StatusFlags flags) implements Rule {
    }

    /**
     * New records of a log.
     *
     * @param count how many
     */
    record Records(int count) implements Rule {
    }

    /**
     * The alarm of an input, an output or a value.
     *
     * @param reporting how it reports
     * @param rule the condition: limits, states or feedback
     */
    record Alarm(Reporting reporting, Rule rule) implements EventSpec {
    }

    /**
     * An Event Enrollment: an alarm on a property of another object of the device.
     *
     * @param object the object that it watches
     * @param reporting how it reports
     * @param rule the condition
     */
    record Watch(ObjectIdentifier object, Reporting reporting, Rule rule) implements EventSpec {
    }

    /**
     * A Notification Class.
     *
     * @param priorities the priorities to offnormal, to fault and to normal, 0 to 255
     * @param ackRequired the transitions that a person must acknowledge
     * @param recipients the destinations
     */
    record NotificationClass(List<Integer> priorities, EventTransitions ackRequired, List<Destination> recipients)
            implements EventSpec {
        /** Copies the lists. */
        public NotificationClass {
            priorities = List.copyOf(priorities);
            recipients = List.copyOf(recipients);
        }
    }

    /**
     * A Notification Forwarder.
     *
     * @param recipients the permanent destinations
     * @param processId forward only what was sent to this process
     * @param localOnly forward only the events of this device
     */
    record Forwarder(List<Destination> recipients, OptionalLong processId, boolean localOnly) implements EventSpec {
        /** Copies the list. */
        public Forwarder {
            recipients = List.copyOf(recipients);
        }
    }

    /**
     * An Event Log.
     *
     * @param buffer the Buffer_Size
     * @param stopWhenFull whether the log stops when it is full; else the oldest record goes
     * @param localOnly record only the events of this device
     */
    record EventLog(int buffer, boolean stopWhenFull, boolean localOnly) implements EventSpec {
    }

    /**
     * An Alert Enrollment: standard input issues its alerts.
     *
     * @param notificationClass the instance of a Notification Class object of the same device
     */
    record Alerts(int notificationClass) implements EventSpec {
    }
}
