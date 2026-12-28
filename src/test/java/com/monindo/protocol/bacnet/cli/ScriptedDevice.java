package com.monindo.protocol.bacnet.cli;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ApduParams;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.link.DataLink;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;

/**
 * A device for the tests that answers from a table, for what the server of the tests does not have: Schedule objects
 * and the procedures of backup and restore. It answers Who-Is, ReadProperty, ReadPropertyMultiple, WriteProperty,
 * AtomicReadFile and AtomicWriteFile (stream access), and ReinitializeDevice with the states of backup and restore.
 * Other confirmed services get a Reject.
 */
public final class ScriptedDevice implements AutoCloseable {

    private static final DecodeLimits LIMITS = DecodeLimits.DEFAULT;

    private final DataLink link;
    private final int instance;
    private final ObjectIdentifier device;
    private final Map<String, BACnetValue> properties = new ConcurrentHashMap<>();
    private final Map<Integer, byte[]> files = new ConcurrentHashMap<>();
    private final Map<Integer, List<byte[]>> recordFiles = new ConcurrentHashMap<>();
    /** The services that the device received, in order. */
    public final List<String> received = new CopyOnWriteArrayList<>();
    private final Map<Integer, UnaryOperator<byte[]>> services = new ConcurrentHashMap<>();
    private final Map<Integer, byte[]> parameters = new ConcurrentHashMap<>();
    private volatile String password;
    private volatile int backupState;
    private volatile Duration offset = Duration.ZERO;
    private volatile long malformed = -1;
    private volatile boolean slowBackup;

    /**
     * Starts a device on the network.
     *
     * @param network the network
     * @param mac the MAC address
     * @param instance the device instance
     */
    public ScriptedDevice(InMemoryNetwork network, byte mac, int instance) throws IOException {
        this.instance = instance;
        this.device = new ObjectIdentifier(ObjectType.DEVICE, instance);
        this.link = network.link(new byte[] {mac});
        put(device, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Scripted " + instance));
        put(device, PropertyIdentifier.VENDOR_IDENTIFIER, new BACnetValue.Unsigned(999));
        put(device, PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED, new BACnetValue.Unsigned(480));
        put(device, PropertyIdentifier.BACKUP_AND_RESTORE_STATE, new BACnetValue.Enumerated(0));
        put(device, PropertyIdentifier.BACKUP_PREPARATION_TIME, new BACnetValue.Unsigned(0));
        put(device, PropertyIdentifier.RESTORE_PREPARATION_TIME, new BACnetValue.Unsigned(0));
        put(device, PropertyIdentifier.RESTORE_COMPLETION_TIME, new BACnetValue.Unsigned(0));
        put(device, PropertyIdentifier.UTC_OFFSET, new BACnetValue.Signed(0));
        put(device, PropertyIdentifier.DAYLIGHT_SAVINGS_STATUS, new BACnetValue.Bool(false));
        boolean[] services = new boolean[41];
        for (int bit : new int[] {6, 7, 12, 14, 15, 20, 32, 36}) {
            services[bit] = true;
        }
        put(device, PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED, new BACnetValue.BitString(services));
        link.start(this::receive);
    }

    /** The device instance. */
    public int instance() {
        return instance;
    }

    /** Sets a property. */
    public ScriptedDevice put(ObjectIdentifier o, PropertyIdentifier p, BACnetValue v) {
        properties.put(key(o, p.value(), OptionalLong.empty()), v);
        return this;
    }

    /** Removes a property. */
    public void remove(ObjectIdentifier o, PropertyIdentifier p) {
        properties.remove(key(o, p.value(), OptionalLong.empty()));
    }

    /** A property, or {@code null}. */
    public BACnetValue get(ObjectIdentifier o, PropertyIdentifier p) {
        return properties.get(key(o, p.value(), OptionalLong.empty()));
    }

    /** Adds a configuration file with stream access. */
    public ScriptedDevice file(int fileInstance, byte[] content) {
        ObjectIdentifier f = new ObjectIdentifier(ObjectType.FILE, fileInstance);
        files.put(fileInstance, content.clone());
        put(f, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("config " + fileInstance));
        put(f, PropertyIdentifier.FILE_ACCESS_METHOD, new BACnetValue.Enumerated(1));
        put(f, PropertyIdentifier.FILE_SIZE, new BACnetValue.Unsigned(content.length));
        List<BACnetValue> list = new ArrayList<>();
        files.keySet().stream().sorted().forEach(i -> list.add(new BACnetValue.ObjectId(
                new ObjectIdentifier(ObjectType.FILE, i))));
        put(device, PropertyIdentifier.CONFIGURATION_FILES, new BACnetValue.ValueList(list));
        return this;
    }

    /** Adds a configuration file with record access. */
    public ScriptedDevice recordFile(int fileInstance, List<byte[]> records) {
        ObjectIdentifier f = new ObjectIdentifier(ObjectType.FILE, fileInstance);
        recordFiles.put(fileInstance, new CopyOnWriteArrayList<>(records));
        put(f, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("records " + fileInstance));
        put(f, PropertyIdentifier.FILE_ACCESS_METHOD, new BACnetValue.Enumerated(0));
        put(f, PropertyIdentifier.RECORD_COUNT, new BACnetValue.Unsigned(records.size()));
        List<BACnetValue> list = new ArrayList<>();
        java.util.stream.Stream.concat(files.keySet().stream(), recordFiles.keySet().stream()).sorted()
                .forEach(i -> list.add(new BACnetValue.ObjectId(new ObjectIdentifier(ObjectType.FILE, i))));
        put(device, PropertyIdentifier.CONFIGURATION_FILES, new BACnetValue.ValueList(list));
        return this;
    }

    /** The records of a file with record access. */
    public List<byte[]> records(int fileInstance) {
        return List.copyOf(recordFiles.get(fileInstance));
    }

    /** The content of a file. */
    public byte[] content(int fileInstance) {
        return files.get(fileInstance).clone();
    }

    /** Asks for this password in ReinitializeDevice. */
    public ScriptedDevice password(String text) {
        this.password = text;
        return this;
    }

    /** Moves the clock of the device. */
    public ScriptedDevice clockOffset(Duration d) {
        this.offset = d;
        return this;
    }

    /** Gives no Local_Date and no Local_Time. */
    public ScriptedDevice withoutClock() {
        this.offset = null;
        return this;
    }

    /** Answers a ReadProperty of this property with a ComplexAck that is cut after the object identifier. */
    public ScriptedDevice malformed(PropertyIdentifier p) {
        this.malformed = p.value();
        return this;
    }

    /** Stays in preparing-for-backup after start-backup, until end-backup. */
    public ScriptedDevice slowBackup() {
        this.slowBackup = true;
        return this;
    }

    /** An answer that makes the device reject the request, with the reason invalid-parameter-data-type. */
    public static final byte[] REJECT = new byte[0];

    /**
     * Makes the device execute another confirmed service.
     *
     * @param service the service
     * @param answer gives the parameters of the answer from those of the request; {@code null} for an answer without
     *        parameters, {@link #REJECT} for a Reject
     * @return this device
     */
    public ScriptedDevice answer(int service, UnaryOperator<byte[]> answer) {
        services.put(service, answer);
        return this;
    }

    /**
     * A write that the device received.
     *
     * @param object the object
     * @param property the property
     * @param value the value
     * @param priority the priority, if the request has one
     */
    public record Write(ObjectIdentifier object, long property, BACnetValue value, OptionalLong priority) {
    }

    /** What the device does with a write: apply it, answer a property error (code), or give no answer. */
    public static final int APPLY = 0;
    /** No answer, and the write is not applied. */
    public static final int SILENT = -1;
    /** An answer that says yes, and the write is not applied. */
    public static final int IGNORE = -2;

    private volatile ToIntFunction<Write> onWrite = w -> APPLY;
    private final Map<Integer, Consumer<byte[]>> unconfirmed = new ConcurrentHashMap<>();

    private volatile java.util.function.LongConsumer onRead = p -> { };

    /** Runs before the answer of each read of a property, with its number: what another client does at that time. */
    public ScriptedDevice onRead(java.util.function.LongConsumer action) {
        this.onRead = action;
        return this;
    }

    /** Decides for each WriteProperty: {@link #APPLY}, {@link #SILENT}, {@link #IGNORE} or a property error code. */
    public ScriptedDevice onWrite(ToIntFunction<Write> decision) {
        this.onWrite = decision;
        return this;
    }

    /** Executes an unconfirmed service. */
    public ScriptedDevice unconfirmed(int service, Consumer<byte[]> action) {
        unconfirmed.put(service, action);
        return this;
    }

    /** Adds a commandable object with empty slots. */
    public ScriptedDevice commandable(ObjectIdentifier o, String name, BACnetValue relinquishDefault) {
        put(o, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of(name));
        put(o, PropertyIdentifier.PRESENT_VALUE, relinquishDefault);
        put(o, PropertyIdentifier.RELINQUISH_DEFAULT, relinquishDefault);
        return put(o, PropertyIdentifier.PRIORITY_ARRAY, new BACnetValue.ValueList(
                java.util.Collections.nCopies(16, (BACnetValue) BACnetValue.Null.INSTANCE)));
    }

    /** The value of a slot of a commandable object. */
    public BACnetValue slot(ObjectIdentifier o, int priority) {
        return ((BACnetValue.ValueList) get(o, PropertyIdentifier.PRIORITY_ARRAY)).values().get(priority - 1);
    }

    /** Commands a commandable object, as another client does. */
    public void command(ObjectIdentifier o, int priority, BACnetValue value) {
        List<BACnetValue> slots = new ArrayList<>(((BACnetValue.ValueList) get(o, PropertyIdentifier.PRIORITY_ARRAY))
                .values());
        slots.set(priority - 1, value);
        put(o, PropertyIdentifier.PRIORITY_ARRAY, new BACnetValue.ValueList(slots));
        put(o, PropertyIdentifier.PRESENT_VALUE, slots.stream().filter(v -> !(v instanceof BACnetValue.Null))
                .findFirst().orElse(get(o, PropertyIdentifier.RELINQUISH_DEFAULT)));
    }

    /** The parameters of the last request of a confirmed service, or of an unconfirmed one: 1000 more. */
    public byte[] parameters(int service) {
        return parameters.get(service);
    }

    /** Sets the state of backup and restore, for a device whose ReinitializeDevice the test answers. */
    public ScriptedDevice backupState(int state) {
        this.backupState = state;
        return this;
    }

    /** The state of backup and restore. */
    public int backupState() {
        return backupState;
    }

    /** Broadcasts an unconfirmed event notification about an analog value that went above its high limit. */
    public void announceAlarm(int objectInstance, String message) throws IOException {
        AlarmEventCodec.EventNotificationData n = new AlarmEventCodec.EventNotificationData(7, device,
                new ObjectIdentifier(ObjectType.ANALOG_VALUE, objectInstance), new TimeStamp.OfSequenceNumber(1), 10,
                100, EventType.OUT_OF_RANGE, BACnetValue.CharacterString.of(message), NotifyType.ALARM, true,
                EventState.NORMAL, EventState.HIGH_LIMIT, List.of());
        send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION,
                AlarmEventCodec.encodeEventNotification(n, 480)), null);
    }

    private static String key(ObjectIdentifier o, long p, OptionalLong index) {
        return o.encoded() + ":" + p + (index.isPresent() ? "[" + index.getAsLong() + "]" : "");
    }

    private void receive(byte[] npdu, BACnetAddress source) {
        try {
            ByteReader r = new ByteReader(npdu, 0, npdu.length);
            Npdu n = NpduCodec.decode(r);
            if (n.isNetworkMessage()) {
                return;
            }
            switch (ApduCodec.decode(r)) {
                case Apdu.UnconfirmedRequest u when u.serviceChoice() == ServiceChoice.WHO_IS -> {
                    DiscoveryCodec.WhoIs w = DiscoveryCodec.decodeWhoIs(u.parameters(), LIMITS);
                    if (w.low().isEmpty() || (w.low().getAsLong() <= instance && instance <= w.high().getAsLong())) {
                        send(new Apdu.UnconfirmedRequest(ServiceChoice.I_AM,
                                DiscoveryCodec.encodeIAm(device, 480, 3, 999)), null);
                    }
                }
                case Apdu.UnconfirmedRequest u when u.serviceChoice() == ServiceChoice.TIME_SYNCHRONIZATION ->
                    received.add("time-synchronization");
                case Apdu.UnconfirmedRequest u when u.serviceChoice() == ServiceChoice.UTC_TIME_SYNCHRONIZATION ->
                    received.add("utc-time-synchronization");
                case Apdu.UnconfirmedRequest u -> {
                    received.add("unconfirmed " + u.serviceChoice());
                    parameters.put(1000 + u.serviceChoice(), u.parameters());
                    unconfirmed.getOrDefault(u.serviceChoice(), x -> { }).accept(u.parameters());
                }
                case Apdu.ConfirmedRequest c -> {
                    received.add(Integer.toString(c.serviceChoice()));
                    confirmed(c, source);
                }
                default -> {
                }
            }
        } catch (DecodeException | IOException | RuntimeException e) {
            received.add("failure: " + e);
        }
    }

    private void confirmed(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        parameters.put(c.serviceChoice(), c.parameters());
        if (services.containsKey(c.serviceChoice())) {
            byte[] answer = services.get(c.serviceChoice()).apply(c.parameters());
            if (answer == null) {
                simpleAck(c, from);
            } else if (answer == REJECT) {
                send(new Apdu.Reject(c.invokeId(), 3), from);
            } else {
                send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), answer), from);
            }
            return;
        }
        switch (c.serviceChoice()) {
            case ServiceChoice.READ_PROPERTY -> readProperty(c, from);
            case ServiceChoice.READ_PROPERTY_MULTIPLE -> readPropertyMultiple(c, from);
            case ServiceChoice.WRITE_PROPERTY -> writeProperty(c, from);
            case ServiceChoice.ATOMIC_READ_FILE -> readFile(c, from);
            case ServiceChoice.ATOMIC_WRITE_FILE -> writeFile(c, from);
            case ServiceChoice.REINITIALIZE_DEVICE -> reinitialize(c, from);
            default -> send(new Apdu.Reject(c.invokeId(), 9), from);
        }
    }

    private void readProperty(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier o = p.contextObjectId(0, "object");
        long property = p.contextEnumerated(1, "property");
        OptionalLong index = p.optionalContextUnsigned(2, "index");
        p.expectEnd();
        if (property == malformed) {
            ByteWriter cut = new ByteWriter(16);
            ValueCodec.writeContextObjectId(cut, 0, o);
            send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), cut.toByteArray()), from);
            return;
        }
        BACnetValue v = value(o, property, index);
        if (v == null) {
            error(c, from, 2, 32);
            return;
        }
        ByteWriter w = new ByteWriter(1476);
        ValueCodec.writeContextObjectId(w, 0, o);
        ValueCodec.writeContextUnsigned(w, 1, property);
        if (index.isPresent()) {
            ValueCodec.writeContextUnsigned(w, 2, index.getAsLong());
        }
        TagCodec.writeOpening(w, 3);
        ValueCodec.encode(w, v);
        TagCodec.writeClosing(w, 3);
        send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
    }

    private BACnetValue value(ObjectIdentifier o, long property, OptionalLong index) {
        onRead.accept(property);
        if (property == PropertyIdentifier.BACKUP_AND_RESTORE_STATE.value() && o.equals(device)) {
            return new BACnetValue.Enumerated(backupState);
        }
        if (offset != null && o.equals(device) && (property == PropertyIdentifier.LOCAL_DATE.value()
                || property == PropertyIdentifier.LOCAL_TIME.value())) {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).plus(offset);
            return property == PropertyIdentifier.LOCAL_DATE.value()
                    ? new BACnetValue.Date(now.getYear(), now.getMonthValue(), now.getDayOfMonth(),
                            now.getDayOfWeek().getValue())
                    : new BACnetValue.Time(now.getHour(), now.getMinute(), now.getSecond(), now.getNano() / 10_000_000);
        }
        if (property == PropertyIdentifier.RECORD_COUNT.value() && recordFiles.containsKey(o.instance())
                && o.type().equals(ObjectType.FILE)) {
            return new BACnetValue.Unsigned(recordFiles.get(o.instance()).size());
        }
        if (property == PropertyIdentifier.FILE_SIZE.value() && files.containsKey(o.instance())
                && o.type().equals(ObjectType.FILE)) {
            return new BACnetValue.Unsigned(files.get(o.instance()).length);
        }
        BACnetValue v = properties.get(key(o, property, OptionalLong.empty()));
        if (index.isPresent() && v instanceof BACnetValue.ValueList l) {
            long i = index.getAsLong();
            return i == 0 ? new BACnetValue.Unsigned(l.values().size())
                    : i <= l.values().size() ? l.values().get((int) i - 1) : null;
        }
        return index.isPresent() ? null : v;
    }

    private void readPropertyMultiple(Apdu.ConfirmedRequest c, BACnetAddress from)
            throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ByteWriter w = new ByteWriter(1476);
        while (!p.atEnd()) {
            ObjectIdentifier o = p.contextObjectId(0, "object");
            ValueCodec.writeContextObjectId(w, 0, o);
            p.opening(1, "list");
            TagCodec.writeOpening(w, 1);
            while (!p.nextIsClosing(1)) {
                long property = p.contextEnumerated(0, "property");
                OptionalLong index = p.optionalContextUnsigned(1, "index");
                ValueCodec.writeContextUnsigned(w, 2, property);
                if (index.isPresent()) {
                    ValueCodec.writeContextUnsigned(w, 3, index.getAsLong());
                }
                BACnetValue v = value(o, property, index);
                if (v != null) {
                    TagCodec.writeOpening(w, 4);
                    ValueCodec.encode(w, v);
                    TagCodec.writeClosing(w, 4);
                } else {
                    TagCodec.writeOpening(w, 5);
                    ValueCodec.writeUnsigned(w, 9, false, 2);
                    ValueCodec.writeUnsigned(w, 9, false, 32);
                    TagCodec.writeClosing(w, 5);
                }
            }
            p.closing(1, "list");
            TagCodec.writeClosing(w, 1);
        }
        if (w.size() > 470) {
            send(new Apdu.Abort(true, c.invokeId(), 4), from);
            return;
        }
        send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
    }

    private void writeProperty(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier o = p.contextObjectId(0, "object");
        long property = p.contextEnumerated(1, "property");
        p.optionalContextUnsigned(2, "index");
        BACnetValue value = ApduParams.toValue(p.constructed(3, "value"));
        OptionalLong priority = p.optionalContextUnsigned(4, "priority");
        p.expectEnd();
        int decision = onWrite.applyAsInt(new Write(o, property, value, priority));
        if (decision == SILENT) {
            return;
        }
        if (decision == IGNORE) {
            simpleAck(c, from);
            return;
        }
        if (decision > 0) {
            error(c, from, 2, decision);
            return;
        }
        if (property == PropertyIdentifier.PRESENT_VALUE.value() && get(o, PropertyIdentifier.PRIORITY_ARRAY) != null) {
            command(o, (int) priority.orElse(16), value);
            simpleAck(c, from);
            return;
        }
        if (priority.isPresent() && property == PropertyIdentifier.PRESENT_VALUE.value()
                && get(o, PropertyIdentifier.PRIORITY_ARRAY) == null) {
            error(c, from, 2, 40); // as strict as some real devices: no priority without a priority array
            return;
        }
        if (property == PropertyIdentifier.RECORD_COUNT.value() && recordFiles.containsKey(o.instance())) {
            List<byte[]> r = recordFiles.get(o.instance());
            int n = (int) ((BACnetValue.Unsigned) value).value();
            recordFiles.put(o.instance(), new CopyOnWriteArrayList<>(r.subList(0, Math.min(n, r.size()))));
            simpleAck(c, from);
            return;
        }
        if (property == PropertyIdentifier.FILE_SIZE.value() && files.containsKey(o.instance())) {
            files.put(o.instance(), Arrays.copyOf(files.get(o.instance()),
                    (int) ((BACnetValue.Unsigned) value).value()));
            simpleAck(c, from);
            return;
        }
        String k = key(o, property, OptionalLong.empty());
        if (!properties.containsKey(k)) {
            error(c, from, 2, 32);
            return;
        }
        properties.put(k, value);
        simpleAck(c, from);
    }

    private void readFile(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier o = ((BACnetValue.ObjectId) p.applicationValue("file")).value();
        if (p.nextIsOpening(1)) {
            p.opening(1, "record");
            long first = p.applicationSigned("start");
            long n = p.applicationUnsigned("count");
            p.closing(1, "record");
            List<byte[]> r = recordFiles.get(o.instance());
            if (r == null || first > r.size()) {
                error(c, from, 5, 27);
                return;
            }
            int last = (int) Math.min(r.size(), first + n);
            ByteWriter w = new ByteWriter(1476);
            ValueCodec.encode(w, new BACnetValue.Bool(last == r.size()));
            TagCodec.writeOpening(w, 1);
            ValueCodec.encode(w, new BACnetValue.Signed(first));
            ValueCodec.encode(w, new BACnetValue.Unsigned(last - first));
            for (int i = (int) first; i < last; i++) {
                ValueCodec.encode(w, new BACnetValue.OctetString(r.get(i)));
            }
            TagCodec.writeClosing(w, 1);
            send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
            return;
        }
        p.opening(0, "stream");
        long start = p.applicationSigned("start");
        long count = p.applicationUnsigned("count");
        p.closing(0, "stream");
        byte[] content = files.get(o.instance());
        if (content == null) {
            error(c, from, 1, 31);
            return;
        }
        if (start > content.length || (start == content.length && content.length == 0)) {
            error(c, from, 5, 27);
            return;
        }
        int end = (int) Math.min(content.length, start + count);
        ByteWriter w = new ByteWriter(1476);
        ValueCodec.encode(w, new BACnetValue.Bool(end == content.length));
        TagCodec.writeOpening(w, 0);
        ValueCodec.writeSigned(w, 3, false, start);
        ValueCodec.encode(w, new BACnetValue.OctetString(Arrays.copyOfRange(content, (int) start, end)));
        TagCodec.writeClosing(w, 0);
        send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
    }

    private void writeFile(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier o = ((BACnetValue.ObjectId) p.applicationValue("file")).value();
        if (p.nextIsOpening(1)) {
            p.opening(1, "record");
            long first = p.applicationSigned("start");
            long n = p.applicationUnsigned("count");
            List<byte[]> data = new ArrayList<>();
            for (long i = 0; i < n; i++) {
                data.add(((BACnetValue.OctetString) p.applicationValue("record")).octets());
            }
            p.closing(1, "record");
            List<byte[]> r = recordFiles.get(o.instance());
            if (r == null) {
                error(c, from, 1, 31);
                return;
            }
            List<byte[]> next = new ArrayList<>(r.subList(0, (int) Math.min(first, r.size())));
            next.addAll(data);
            recordFiles.put(o.instance(), new CopyOnWriteArrayList<>(next));
            ByteWriter w = new ByteWriter(16);
            ValueCodec.writeSigned(w, 1, true, first);
            send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
            return;
        }
        p.opening(0, "stream");
        long start = p.applicationSigned("start");
        byte[] data = ((BACnetValue.OctetString) p.applicationValue("data")).octets();
        p.closing(0, "stream");
        byte[] content = files.get(o.instance());
        if (content == null) {
            error(c, from, 1, 31);
            return;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(content, 0, (int) Math.min(start, content.length));
        out.write(data);
        files.put(o.instance(), out.toByteArray());
        ByteWriter w = new ByteWriter(16);
        ValueCodec.writeSigned(w, 0, true, start);
        send(new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), w.toByteArray()), from);
    }

    private void reinitialize(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        int state = (int) p.contextEnumerated(0, "state");
        String given = p.nextIsContext(1) ? p.contextCharacterString(1, "password").text() : null;
        received.add("reinit " + state + (given == null ? "" : " with password"));
        if (password != null && !password.equals(given)) {
            error(c, from, 4, 26);
            return;
        }
        switch (state) {
            case 2 -> {
                if (backupState != 0) {
                    error(c, from, 0, 2);
                    return;
                }
                backupState = slowBackup ? 1 : 3;
            }
            case 3, 6 -> backupState = 0;
            case 4 -> {
                if (backupState != 0) {
                    error(c, from, 0, 2);
                    return;
                }
                backupState = 4;
            }
            case 5 -> {
                if (backupState != 4) {
                    error(c, from, 0, 2);
                    return;
                }
                backupState = 0;
            }
            default -> {
            }
        }
        simpleAck(c, from);
    }

    private void simpleAck(Apdu.ConfirmedRequest c, BACnetAddress from) throws IOException {
        send(new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()), from);
    }

    private void error(Apdu.ConfirmedRequest c, BACnetAddress from, int errorClass, int code) throws IOException {
        ByteWriter w = new ByteWriter(16);
        ValueCodec.writeUnsigned(w, 9, false, errorClass);
        ValueCodec.writeUnsigned(w, 9, false, code);
        send(new Apdu.Error(c.invokeId(), c.serviceChoice(), w.toByteArray()), from);
    }

    private void send(Apdu apdu, BACnetAddress to) throws IOException {
        ByteWriter w = new ByteWriter(1500);
        NpduCodec.encodeApduHeader(w, false, -1, new byte[0]);
        ApduCodec.encode(w, apdu);
        if (to == null) {
            link.broadcast(w.toByteArray());
        } else {
            link.send(w.toByteArray(), to);
        }
    }

    @Override
    public void close() {
        link.close();
    }
}
