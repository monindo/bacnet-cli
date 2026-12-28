package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.type.CalendarEntry;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.DateRange;
import com.monindo.protocol.bacnet.type.SpecialEvent;
import java.util.List;
import java.util.Optional;

/** The settings of a Schedule or a Calendar object of {@code serve}. Immutable. */
public sealed interface ScheduleSpec {

    /**
     * A Schedule: it writes its value to objects of the same device.
     *
     * @param byDefault the value when no time value applies; NULL releases the priority
     * @param weekly the seven days, Monday first
     * @param exceptions the special days
     * @param period the dates on which the schedule applies; empty: always
     * @param targets the outputs and the values that get the value
     * @param priority the priority of the writes, 1 to 16
     */
    record Schedule(BACnetValue byDefault, Optional<List<DailySchedule>> weekly, List<SpecialEvent> exceptions,
            Optional<DateRange> period, List<ObjectIdentifier> targets, int priority) implements ScheduleSpec {
        /** Copies the lists. */
        public Schedule {
            weekly = weekly.map(List::copyOf);
            exceptions = List.copyOf(exceptions);
            targets = List.copyOf(targets);
        }
    }

    /**
     * A Calendar.
     *
     * @param dates the dates on which it is true
     */
    record Calendar(List<CalendarEntry> dates) implements ScheduleSpec {
        /** Copies the list. */
        public Calendar {
            dates = List.copyOf(dates);
        }
    }
}
