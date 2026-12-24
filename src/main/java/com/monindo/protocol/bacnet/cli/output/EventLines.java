package com.monindo.protocol.bacnet.cli.output;

import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Writes one line for each diagnostic event of a running command. It holds the events of the start until
 * {@link #release()}, so that they come after the report lines. Thread-safe.
 */
public final class EventLines {

    /** The most events held before the release. */
    private static final int HELD_EVENTS = 64;

    private final Consumer<String> out;
    private final List<String> held = new ArrayList<>();
    private boolean released;
    private int dropped;

    /**
     * Makes the writer of one run.
     *
     * @param out receives each line
     */
    public EventLines(Consumer<String> out) {
        this.out = out;
    }

    /**
     * Writes an event, or holds it until the release.
     *
     * @param e the event
     */
    public void event(DiagnosticEvent e) {
        String line = "event: " + e.time() + " " + e.kind().severity() + " " + e.kind() + " "
                + e.optionalPeer().map(Object::toString).orElse("-") + " " + Text.oneLine(e.detail());
        synchronized (held) {
            if (!released) {
                if (held.size() < HELD_EVENTS) {
                    held.add(line);
                } else {
                    dropped++;
                }
                return;
            }
        }
        out.accept(line);
    }

    /** Writes the held events, then lets the next events go out at once. */
    public void release() {
        synchronized (held) {
            held.forEach(out);
            if (dropped > 0) {
                out.accept("event: " + dropped + " more events during the start, not shown");
                dropped = 0;
            }
            held.clear();
            released = true;
        }
    }
}
