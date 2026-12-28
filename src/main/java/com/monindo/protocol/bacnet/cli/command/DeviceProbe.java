package com.monindo.protocol.bacnet.cli.command;

import static com.monindo.protocol.bacnet.cli.command.ProbeReport.outcome;

import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.cli.Context;
import com.monindo.protocol.bacnet.cli.Session;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Check;
import com.monindo.protocol.bacnet.cli.command.ProbeReport.Finding;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The state of the checks of one device: what the device said about itself, its objects, and the findings of the check
 * that runs. The checks run one after the other, in one thread. Not thread-safe.
 */
final class DeviceProbe {

    final DeviceIdentifier dev;
    final ObjectIdentifier deviceObject;
    final Session session;
    /** The identity of the device in the report. */
    final Map<String, Object> peer = new LinkedHashMap<>();
    /** The points in the report: names, values and units. */
    final List<Map<String, Object>> points = new ArrayList<>();
    int morePoints;
    Optional<DiscoveredDevice> found = Optional.empty();
    Optional<BACnetValue> services = Optional.empty();
    Optional<BACnetValue> name = Optional.empty();
    List<ObjectIdentifier> objects = List.of();
    boolean answered;
    int requests;
    private List<Finding> findings = new ArrayList<>();
    private int more;
    /** Counted down by {@link #stop()}, from another thread: the only state that two threads share. */
    private final CountDownLatch stopped;

    DeviceProbe(Context context, DeviceIdentifier dev) {
        this.stopped = new CountDownLatch(1);
        this.dev = dev;
        this.deviceObject = ObjectIdentifier.of(ObjectType.DEVICE, dev.instance());
        this.session = context.session();
    }

    /** Stops the checks, from another thread: the next request fails, so that nothing opens the client again. */
    void stop() {
        stopped.countDown();
    }

    /**
     * Fails when the run was stopped. Call it before each request of a check, and after each wait.
     *
     * @throws InterruptedException after {@link #stop()}
     */
    void running() throws InterruptedException {
        if (stopped.getCount() == 0) {
            throw new InterruptedException("the checks stopped");
        }
    }

    /**
     * Waits, and fails at once when the run stops.
     *
     * @throws InterruptedException after {@link #stop()}
     */
    void pause(Duration d) throws InterruptedException {
        if (stopped.await(d.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new InterruptedException("the checks stopped");
        }
    }

    /** Whether {@link #stop()} was called. */
    boolean isStopped() {
        return stopped.getCount() == 0;
    }

    /** Keeps one finding of the check that runs. */
    void find(String where, String problem, Map<String, Object> actual) {
        if (findings.size() < ProbeReport.MAX_FINDINGS) {
            findings.add(new Finding(where, problem, actual));
        } else {
            more++;
        }
    }

    boolean clean() {
        return findings.isEmpty();
    }

    /** Ends a check: {@code pass} without a finding, else {@code fail}. */
    Check end(String name, String expected, Map<String, Object> facts, int sent) {
        return end(name, expected, "", clean() ? ProbeReport.PASS : ProbeReport.FAIL, facts, sent);
    }

    /** Ends a check with an outcome; the findings go into the report only for {@code fail} and {@code variant}. */
    Check end(String name, String expected, String reason, String outcome, Map<String, Object> facts, int sent) {
        boolean keep = outcome.equals(ProbeReport.FAIL) || outcome.equals(ProbeReport.VARIANT);
        Check c = new Check(name, outcome, expected, reason, sent, keep ? List.copyOf(findings) : List.of(),
                keep ? more : 0, facts);
        findings = new ArrayList<>();
        more = 0;
        return c;
    }

    Check notApplicable(String name, String expected, String reason) {
        return end(name, expected, reason, ProbeReport.NOT_APPLICABLE, Map.of(), 0);
    }

    /** One ReadProperty: the value, or the failure. */
    Answer read(ObjectIdentifier o, PropertyReference ref) throws InterruptedException {
        running();
        requests++;
        try {
            BACnetValue v = session.await(session.client().readProperty(dev, o, ref));
            answered = true;
            return new Answer(Optional.of(v), Optional.empty());
        } catch (BACnetException e) {
            if (!(e instanceof BACnetTimeoutException) && !(e instanceof BACnetDeviceNotFoundException)) {
                answered = true;
            }
            return new Answer(Optional.empty(), Optional.of(e));
        }
    }

    /** Whether the device announces that it executes a service. */
    boolean executes(String service) {
        return Capabilities.executes(services, service).orElse(false);
    }

    /** The first objects of some types, in the order of the Object_List. */
    List<ObjectIdentifier> first(int max, ObjectType... types) {
        List<ObjectType> wanted = List.of(types);
        return objects.stream().filter(o -> wanted.contains(o.type())).limit(max).toList();
    }

    /**
     * The answer of one request: a value or a failure.
     *
     * @param value the value
     * @param failure the failure
     */
    record Answer(Optional<BACnetValue> value, Optional<BACnetException> failure) {

        boolean ok() {
            return value.isPresent();
        }

        /** Whether the device answered with an error of this class and one of these codes. */
        boolean error(ErrorClass c, ErrorCode... codes) {
            return failure.isPresent() && DeviceProbe.error(failure.get(), codes)
                    && ((BACnetErrorException) failure.get()).error().errorClass().equals(c);
        }

        /** The normalised outcome. */
        Map<String, Object> actual() {
            return value.map(ProbeReport::ok).orElseGet(() -> outcome(failure.orElseThrow()));
        }
    }

    /** Whether a failure is an error of the device with one of these codes. */
    static boolean error(BACnetException e, ErrorCode... codes) {
        return e instanceof BACnetErrorException x && List.of(codes).contains(x.error().errorCode());
    }
}
