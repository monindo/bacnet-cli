package com.monindo.protocol.bacnet.cli.serve;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.cli.config.Limits;
import com.monindo.protocol.bacnet.cli.config.SiteProfile;
import com.monindo.protocol.bacnet.cli.sim.Generator;
import com.monindo.protocol.bacnet.server.TimeMaster;
import com.monindo.protocol.bacnet.type.Recipient;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * A {@code serve} configuration, read and checked by {@link ServeConfigReader}: the devices to publish, the source of
 * each value, the writes that the network may make and what they run. Immutable.
 *
 * @param file the configuration file, absolute
 * @param gateway the gateway, when the devices are published behind one
 * @param devices the devices: one without a gateway, one or more behind it
 * @param network the {@code network} section, as in a site profile
 * @param foreignDevice the {@code foreign-device} section, as in a site profile
 * @param secureConnect the {@code secure-connect} section, as in a site profile
 * @param allowFrom the requesters whose writes the devices may accept; empty: every write is refused
 * @param allowSecureConnect whether every node that the BACnet/SC hub accepts may write; no effect on another network
 * @param alarms who may acknowledge alarms and change who receives them; nobody by default
 * @param management who may create and delete objects; nobody by default
 * @param control who may disable the communication of the devices and restart them; nobody by default
 * @param stateDir the directory that keeps the accepted writes across restarts
 * @param bounds the limits of the sources and scripts
 */
public record ServeConfig(Path file, Optional<Gateway> gateway, List<Device> devices,
        Optional<SiteProfile.Network> network, Optional<SiteProfile.ForeignDeviceSettings> foreignDevice,
        Optional<SiteProfile.ScSettings> secureConnect, List<InetAddress> allowFrom, boolean allowSecureConnect,
        AlarmAccess alarms, ObjectManagement management, DeviceControl control, Optional<Path> stateDir,
        Bounds bounds) {

    /**
     * Copies the lists.
     *
     * @throws NullPointerException if a component is {@code null}
     */
    public ServeConfig {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(gateway, "gateway");
        devices = List.copyOf(devices);
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(foreignDevice, "foreignDevice");
        Objects.requireNonNull(secureConnect, "secureConnect");
        allowFrom = List.copyOf(allowFrom);
        Objects.requireNonNull(alarms, "alarms");
        Objects.requireNonNull(management, "management");
        Objects.requireNonNull(control, "control");
        Objects.requireNonNull(stateDir, "stateDir");
        Objects.requireNonNull(bounds, "bounds");
    }

    /**
     * The device with this instance.
     *
     * @param instance the device instance
     * @return the device, or empty
     */
    public Optional<Device> device(int instance) {
        return devices.stream().filter(d -> d.instance() == instance).findFirst();
    }

    /**
     * Who may do something with the alarms of the devices.
     *
     * @param acknowledgeFrom the addresses that may acknowledge an alarm
     * @param acknowledgeSecureConnect whether every node that the BACnet/SC hub accepts may acknowledge
     * @param recipientsFrom the addresses that may change the recipient lists and subscribe to a forwarder
     * @param recipientsSecureConnect whether every node that the BACnet/SC hub accepts may do this
     */
    public record AlarmAccess(List<InetAddress> acknowledgeFrom, boolean acknowledgeSecureConnect,
            List<InetAddress> recipientsFrom, boolean recipientsSecureConnect) {

        /** Nobody. */
        public static final AlarmAccess NONE = new AlarmAccess(List.of(), false, List.of(), false);

        /** Copies the lists. */
        public AlarmAccess {
            acknowledgeFrom = List.copyOf(acknowledgeFrom);
            recipientsFrom = List.copyOf(recipientsFrom);
        }
    }

    /**
     * Who may create value objects, and delete the objects that the network created.
     *
     * @param from the addresses that may do it
     * @param secureConnect whether every node that the BACnet/SC hub accepts may do it
     * @param maxObjects the most objects that the network may create in one device
     */
    public record ObjectManagement(List<InetAddress> from, boolean secureConnect, int maxObjects) {

        /** Nobody. */
        public static final ObjectManagement NONE = new ObjectManagement(List.of(), false, Limits.SERVE_CREATED);

        /** Copies the list. */
        public ObjectManagement {
            from = List.copyOf(from);
        }

        /** Whether the file permits it to somebody. */
        public boolean permitted() {
            return !from.isEmpty() || secureConnect;
        }
    }

    /**
     * Who may disable the communication of a device and restart it.
     *
     * @param from the addresses that may do it
     * @param secureConnect whether every node that the BACnet/SC hub accepts may do it
     * @param password where the password comes from that each request must carry; empty: no password
     */
    public record DeviceControl(List<InetAddress> from, boolean secureConnect,
            Optional<SiteProfile.SecretReference> password) {

        /** Nobody. */
        public static final DeviceControl NONE = new DeviceControl(List.of(), false, Optional.empty());

        /** Copies the list. */
        public DeviceControl {
            from = List.copyOf(from);
            Objects.requireNonNull(password, "password");
        }

        /** Whether the file permits it to somebody. */
        public boolean permitted() {
            return !from.isEmpty() || secureConnect;
        }
    }

    /**
     * The content of a File object.
     *
     * @param path the file that gives the content at the start; empty: the object starts empty
     * @param type the File_Type
     * @param maxSize the most bytes of the content
     */
    public record Content(Optional<Path> path, Optional<String> type, int maxSize) {
    }

    /**
     * The gateway of the devices.
     *
     * @param instance the instance of the gateway device
     * @param name the name of the gateway device
     * @param vendorId the vendor identifier of the gateway device
     * @param network the number of the network of the gateway, 1 to 65534
     * @param virtualNetwork the number of the network of the devices, 1 to 65534
     */
    public record Gateway(int instance, String name, int vendorId, int network, int virtualNetwork) {
    }

    /**
     * One device.
     *
     * @param instance the device instance, 0 to 4194302
     * @param name the device name
     * @param vendorId the vendor identifier, 0 to 65535
     * @param description the Description of the Device object
     * @param location the Location of the Device object
     * @param timeMaster who gets the time of the device, and when; empty: the device sends no time
     * @param objects the objects, in the order of the file
     */
    public record Device(int instance, String name, int vendorId, Optional<String> description,
            Optional<String> location, Optional<TimeMasterSpec> timeMaster, List<Point> objects) {

        /** Copies the list. */
        public Device {
            Objects.requireNonNull(timeMaster, "timeMaster");
            objects = List.copyOf(objects);
        }

        /**
         * The object with this identifier.
         *
         * @param id the identifier
         * @return the object, or empty
         */
        public Optional<Point> object(ObjectIdentifier id) {
            return objects.stream().filter(p -> p.id().equals(id)).findFirst();
        }
    }

    /**
     * The {@code time-master} section of a device.
     *
     * @param every the interval, whole minutes
     * @param align the time after the start of the hour or of the day; empty: the first message goes at the start
     * @param recipients who gets the local time
     * @param utcRecipients who gets UTC
     */
    public record TimeMasterSpec(Duration every, Optional<Duration> align, List<Recipient> recipients,
            List<Recipient> utcRecipients) {

        /** Copies the lists. */
        public TimeMasterSpec {
            Objects.requireNonNull(every, "every");
            Objects.requireNonNull(align, "align");
            recipients = List.copyOf(recipients);
            utcRecipients = List.copyOf(utcRecipients);
        }

        /** The settings of the server. */
        TimeMaster settings() {
            TimeMaster.Builder b = TimeMaster.builder().interval(every).recipients(recipients)
                    .utcRecipients(utcRecipients);
            align.ifPresent(b::alignIntervals);
            return b.build();
        }
    }

    /**
     * One object of a device.
     *
     * @param id the object identifier
     * @param name the Object_Name
     * @param description the Description
     * @param units the Units of an analog object
     * @param covIncrement the COV_Increment of an analog object
     * @param min the Min_Pres_Value of an analog object
     * @param max the Max_Pres_Value of an analog object
     * @param states the State_Text of a multi-state object; their number is Number_Of_States
     * @param activeText the Active_Text of a binary object
     * @param inactiveText the Inactive_Text of a binary object
     * @param value the first Present_Value; the Relinquish_Default of a commandable object
     * @param writable whether the network may write Present_Value (an output or a value), the
     *        content (a File) or the configuration (a Schedule or a Calendar)
     * @param priorities the priorities that a write may use; empty: any
     * @param source where the value comes from
     * @param onWrite the program that carries out a write
     * @param log what a Trend Log or a Trend Log Multiple records
     * @param content the content of a File object
     * @param event the alarm of the object, or the settings of an object that exists for events
     * @param schedule the settings of a Schedule or a Calendar object
     * @param where the place of the object in the file, {@code file:line:column}
     */
    public record Point(ObjectIdentifier id, String name, Optional<String> description, OptionalInt units,
            Optional<Float> covIncrement, Optional<Float> min, Optional<Float> max, List<String> states,
            Optional<String> activeText, Optional<String> inactiveText, Optional<BACnetValue> value,
            boolean writable, Set<Integer> priorities, Optional<Source> source, Optional<OnWrite> onWrite,
            Optional<Log> log, Optional<Content> content, Optional<EventSpec> event,
            Optional<ScheduleSpec> schedule, String where) {

        /** Copies the collections. */
        public Point {
            states = List.copyOf(states);
            priorities = Set.copyOf(priorities);
        }

        /** Whether the object is an analog input, output or value. */
        public boolean analog() {
            ObjectType t = id.type();
            return t.equals(ObjectType.ANALOG_INPUT) || t.equals(ObjectType.ANALOG_OUTPUT)
                    || t.equals(ObjectType.ANALOG_VALUE);
        }

        /** Whether the object is a binary input, output or value. */
        public boolean binary() {
            ObjectType t = id.type();
            return t.equals(ObjectType.BINARY_INPUT) || t.equals(ObjectType.BINARY_OUTPUT)
                    || t.equals(ObjectType.BINARY_VALUE);
        }

        /** Whether the object is a multi-state input, output or value. */
        public boolean multiState() {
            ObjectType t = id.type();
            return t.equals(ObjectType.MULTI_STATE_INPUT) || t.equals(ObjectType.MULTI_STATE_OUTPUT)
                    || t.equals(ObjectType.MULTI_STATE_VALUE);
        }

        /** Whether the object is an input, an output or a value. */
        public boolean hasValue() {
            return analog() || binary() || multiState();
        }

        /** Whether the object is a File. */
        public boolean file() {
            return content.isPresent();
        }

        /** Whether the object is a Trend Log or a Trend Log Multiple. */
        public boolean trendLog() {
            return id.type().equals(ObjectType.TREND_LOG) || id.type().equals(ObjectType.TREND_LOG_MULTIPLE);
        }
    }

    /** How the text of a source becomes a value. */
    public enum Parse {
        /** A decimal number; for a binary object 0 or 1, for a multi-state object a state number. */
        NUMBER,
        /** {@code true}, {@code false}, {@code 1}, {@code 0}, {@code active}, {@code inactive}, {@code on}, {@code off}. */
        BOOLEAN,
        /** A state number, or one of the state texts of the object; for a binary object its active or inactive text. */
        STATE,
        /** A JSON number, boolean or string, or an object with {@code value} and an optional {@code reliability}. */
        JSON
    }

    /** Where the value of an object comes from. */
    public sealed interface Source {
        /** The name of the kind of source, as in the file. */
        String kind();
    }

    /**
     * A fixed value.
     *
     * @param value the value
     */
    public record Static(BACnetValue value) implements Source {
        @Override
        public String kind() {
            return "static";
        }
    }

    /**
     * The standard output of a program.
     *
     * @param argv the program and its arguments
     * @param every the period
     * @param timeout the longest run
     * @param parse how the output becomes a value
     * @param scale the factor of a number
     * @param offset what is added to a number after the factor
     */
    public record Exec(List<String> argv, Duration every, Duration timeout, Parse parse, double scale, double offset)
            implements Source {
        /** Copies the list. */
        public Exec {
            argv = List.copyOf(argv);
        }

        @Override
        public String kind() {
            return "exec";
        }
    }

    /**
     * The content of a file.
     *
     * @param path the file
     * @param every the period
     * @param parse how the content becomes a value
     * @param scale the factor of a number
     * @param offset what is added to a number after the factor
     */
    public record FileRead(Path path, Duration every, Parse parse, double scale, double offset) implements Source {
        @Override
        public String kind() {
            return "file";
        }
    }

    /**
     * An HTTP or HTTPS answer.
     *
     * @param uri the address, GET only
     * @param pointer the JSON pointer to the value in the answer; empty: the whole answer
     * @param every the period
     * @param timeout the longest request
     * @param parse how the answer, or the value at the pointer, becomes a value
     * @param scale the factor of a number
     * @param offset what is added to a number after the factor
     */
    public record Http(URI uri, Optional<String> pointer, Duration every, Duration timeout, Parse parse, double scale,
            double offset) implements Source {
        @Override
        public String kind() {
            return "http";
        }
    }

    /** JSON lines on standard input. */
    public record Stdin() implements Source {
        @Override
        public String kind() {
            return "stdin";
        }
    }

    /**
     * A generator of test values, on an analog input.
     *
     * @param generator how the value changes
     * @param every the period
     * @param seed the start of the random sequence
     */
    public record Gen(Generator generator, Duration every, long seed) implements Source {
        @Override
        public String kind() {
            return "generator";
        }
    }

    /**
     * The program that carries out a write of Present_Value.
     *
     * @param argv the program and its arguments
     * @param timeout the longest run
     * @param keep whether a failed run keeps the written value ({@code on-failure: keep}); else the write is refused
     */
    public record OnWrite(List<String> argv, Duration timeout, boolean keep) {
        /** Copies the list. */
        public OnWrite {
            argv = List.copyOf(argv);
        }
    }

    /**
     * What a Trend Log or a Trend Log Multiple records.
     *
     * @param objects the logged objects, of the same device: one for a Trend Log, one or more for a Trend Log Multiple
     * @param when when a record is made
     * @param buffer the Buffer_Size
     */
    public record Log(List<ObjectIdentifier> objects, LogWhen when, int buffer) {
        /** Copies the list. */
        public Log {
            objects = List.copyOf(objects);
            Objects.requireNonNull(when, "when");
        }
    }

    /** When a log makes a record. */
    public sealed interface LogWhen {
    }

    /**
     * At an interval.
     *
     * @param every the Log_Interval
     */
    public record Every(Duration every) implements LogWhen {
    }

    /**
     * At each change.
     *
     * @param increment the smallest change of an analog value; empty: the COV_Increment of the object
     */
    public record OnChange(Optional<Float> increment) implements LogWhen {
    }

    /**
     * The limits of the sources and scripts.
     *
     * @param scripts the programs that run at once, for the sources and for the writes each
     * @param outputBytes the most bytes read from a program or a file
     * @param stdinLinesPerSecond the most lines of standard input taken in one second
     * @param httpBytes the most bytes of an HTTP answer
     */
    public record Bounds(int scripts, int outputBytes, int stdinLinesPerSecond, int httpBytes) {
        /** The defaults. */
        public static final Bounds DEFAULT = new Bounds(4, 64 * 1024, 100, 1024 * 1024);
    }
}
