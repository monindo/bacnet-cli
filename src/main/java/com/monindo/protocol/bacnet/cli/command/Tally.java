package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.ok;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.output.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** One check of {@code probe-write} that is running: the objects that it could test, and what it found. */
final class Tally {

    final Map<String, Object> facts = new LinkedHashMap<>();
    private final DeviceProbe p;
    private final ProbeWriter writer;
    private final String name;
    private final String expected;
    private final int start;
    private final Set<String> types = new TreeSet<>();
    private final List<ProbeReport.Finding> findings = new ArrayList<>();
    private int tested;
    private boolean ran;
    private boolean failed;
    private String reason = "";

    Tally(DeviceProbe p, ProbeWriter writer, String name, String expected) {
        this.p = p;
        this.writer = writer;
        this.name = name;
        this.expected = expected;
        this.start = writer.requests();
    }

    /** Counts an object that got a value. */
    void tested(BACnetValue v) {
        tested++;
        types.add(String.valueOf(ok(v).get("type")));
    }

    /** Says that the device took the request of the check: without a finding, the check passes. */
    void ran() {
        ran = true;
    }

    void skip(ObjectIdentifier o, String why) {
        if (reason.isEmpty()) {
            reason = ProbeReport.text(Values.object(o) + ": " + why, 300);
        }
    }

    void fail(String where, String problem, Map<String, Object> actual) {
        failed = true;
        variant(where, problem, actual);
    }

    void variant(String where, String problem, Map<String, Object> actual) {
        findings.add(new ProbeReport.Finding(where, ProbeReport.text(problem, 200), actual));
    }

    Check end(String nothing) {
        return end(nothing, writer.requests() - start);
    }

    Check end(String nothing, int requests) {
        findings.forEach(f -> p.find(f.where(), f.problem(), f.actual()));
        if (tested > 0) {
            facts.put("objects", tested);
            facts.put("types", List.copyOf(types));
        }
        boolean done = ran || tested > 0;
        String outcome = failed ? ProbeReport.FAIL : !findings.isEmpty() ? ProbeReport.VARIANT
                : done ? ProbeReport.PASS : ProbeReport.NOT_APPLICABLE;
        return p.end(name, expected, reason.isEmpty() && !done ? nothing : reason, outcome, facts, requests);
    }
}
