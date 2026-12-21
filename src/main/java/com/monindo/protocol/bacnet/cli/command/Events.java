package com.monindo.protocol.bacnet.cli.command;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.output.Times;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The events of a device from GetEventInformation, page after page, at most {@value Limits#EVENTS}. */
final class Events {

    /** The names of the three transitions, in the order of the time stamps. */
    static final List<String> TRANSITIONS = List.of("to-offnormal", "to-fault", "to-normal");

    private Events() {
    }

    /**
     * The events of a device.
     *
     * @param context the run
     * @param device the device
     * @param truncated set to {@code true} at index 0 when the limit stopped the reading
     * @return the summaries, in the order of the device
     * @throws BACnetException the failure of a request
     * @throws InterruptedException if the thread is interrupted
     */
    static List<EventSummary> read(Context context, DeviceIdentifier device, boolean[] truncated)
            throws BACnetException, InterruptedException {
        Session session = context.session();
        List<EventSummary> out = new ArrayList<>();
        ObjectIdentifier last = null;
        while (true) {
            EventInformation page = session.await(session.client().getEventInformation(device, last));
            for (EventSummary s : page.summaries()) {
                if (out.size() >= Limits.EVENTS) {
                    truncated[0] = true;
                    return out;
                }
                out.add(s);
            }
            if (!page.moreEvents() || page.summaries().isEmpty()) {
                return out;
            }
            last = page.summaries().get(page.summaries().size() - 1).object();
        }
    }

    /** Whether a transition is acknowledged: index 0 to-offnormal, 1 to-fault, 2 to-normal. */
    static boolean acknowledged(EventTransitions t, int index) {
        return switch (index) {
            case 0 -> t.toOffnormal();
            case 1 -> t.toFault();
            default -> t.toNormal();
        };
    }

    /** The transitions that are not acknowledged. */
    static List<String> unacknowledged(EventTransitions t) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            if (!acknowledged(t, i)) {
                out.add(TRANSITIONS.get(i));
            }
        }
        return out;
    }

    /** The JSON form of a summary. */
    static Map<String, Object> json(EventSummary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("object", Values.object(s.object()));
        m.put("eventState", s.eventState().name());
        m.put("unacknowledged", unacknowledged(s.acknowledgedTransitions()));
        Map<String, Object> times = new LinkedHashMap<>();
        for (int i = 0; i < 3; i++) {
            times.put(TRANSITIONS.get(i), Times.timeStamp(s.eventTimeStamps().get(i)));
        }
        m.put("timeStamps", times);
        m.put("notifyType", s.notifyType().name());
        m.put("priorities", s.eventPriorities());
        return m;
    }

    /** The index of the transition into a state: 1 for fault, 2 for normal, 0 for the others. */
    static int transitionInto(String state) {
        return switch (state) {
            case "fault" -> 1;
            case "normal" -> 2;
            default -> 0;
        };
    }
}
