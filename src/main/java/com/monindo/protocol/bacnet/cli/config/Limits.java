package com.monindo.protocol.bacnet.cli.config;

import java.time.Duration;
import java.util.List;

/**
 * The limits and defaults of the CLI (design note, section 10). Every list, scan, watch and file has one. A limit that
 * is reached is reported, never cut silently. {@link #ROWS} is what {@code bacnet describe} shows.
 */
public final class Limits {

    /** The default APDU timeout. */
    public static final Duration TIMEOUT = Duration.ofSeconds(3);
    /** The shortest APDU timeout. */
    public static final Duration MIN_TIMEOUT = Duration.ofMillis(100);
    /** The longest APDU timeout. */
    public static final Duration MAX_TIMEOUT = Duration.ofSeconds(60);
    /** The default number of retries of a confirmed request. */
    public static final int RETRIES = 2;
    /** The largest number of retries. */
    public static final int MAX_RETRIES = 10;
    /** The shortest time to live of a foreign-device registration, in seconds: the library renews it at half. */
    public static final int MIN_TTL = 30;
    /** The longest time to live of a foreign-device registration, in seconds. */
    public static final int MAX_TTL = 65_535;
    /** The time to live of a foreign-device registration when none is given, in seconds. */
    public static final int DEFAULT_TTL = 300;
    /** The default time that a discovery waits for answers. */
    public static final Duration DISCOVER_WAIT = Duration.ofSeconds(3);
    /** The shortest time that a discovery waits. */
    public static final Duration MIN_DISCOVER_WAIT = Duration.ofSeconds(1);
    /** The longest time that a discovery waits. */
    public static final Duration MAX_DISCOVER_WAIT = Duration.ofSeconds(60);
    /** The default number of devices in one discovery. */
    public static final int DEVICES = 5000;
    /** The largest number of devices in one discovery. */
    public static final int MAX_DEVICES = 100_000;
    /** The default number of objects read for one device. */
    public static final int OBJECTS = 10_000;
    /** The largest number of objects read for one device. */
    public static final int MAX_OBJECTS = 100_000;
    /** The default poll interval of {@code watch}. */
    public static final Duration POLL = Duration.ofSeconds(10);
    /** The shortest poll interval of {@code watch}. */
    public static final Duration MIN_POLL = Duration.ofSeconds(1);
    /** The longest poll interval of {@code watch}. */
    public static final Duration MAX_POLL = Duration.ofDays(1);
    /** The shortest {@code watch --duration}. */
    public static final Duration MIN_WATCH = Duration.ofSeconds(1);
    /** The longest {@code watch --duration}. */
    public static final Duration MAX_WATCH = Duration.ofDays(30);
    /** The largest number of objects that one {@code watch} follows. */
    public static final int MAX_WATCHED = 256;
    /** The most values of {@code watch --count}. */
    public static final int MAX_WATCH_COUNT = 1_000_000;
    /** The largest number of points in one points file. */
    public static final int MAX_POINTS = 10_000;
    /** The largest number of {@code ping} requests. */
    public static final int MAX_PINGS = 10_000;
    /** The largest site profile, points file or BACnet/SC file. */
    public static final int MAX_CONFIG_BYTES = 1 << 20;
    /** The cache: the largest number of devices of one site. */
    public static final int CACHE_DEVICES = 5000;
    /** The cache: the largest number of objects of one device. */
    public static final int CACHE_OBJECTS = 10_000;
    /** The cache: the largest file. */
    public static final int CACHE_BYTES = 8 << 20;
    /** The cache: the age after which an entry is not used. */
    public static final Duration CACHE_AGE = Duration.ofHours(24);
    /** The audit trail: the size at which the file turns. */
    public static final long AUDIT_BYTES = 10L << 20;
    /** The audit trail: the old files that are kept. */
    public static final int AUDIT_FILES = 5;
    /** {@code ede export}: the points read from one device. */
    public static final int EDE_POINTS = 10_000;
    /** {@code sim}: the period of the generator. */
    public static final Duration SIM_PERIOD = Duration.ofSeconds(5);
    /** {@code sim}: the shortest period. */
    public static final Duration MIN_SIM_PERIOD = Duration.ofSeconds(1);
    /** {@code sim}: the longest period. */
    public static final Duration MAX_SIM_PERIOD = Duration.ofHours(1);
    /** {@code sim}: the shortest {@code --duration}. */
    public static final Duration MIN_SIM_DURATION = Duration.ofSeconds(1);
    /** {@code sim}: the longest {@code --duration}. */
    public static final Duration MAX_SIM_DURATION = Duration.ofDays(30);
    /** {@code sim}: the requester addresses of {@code --allow-write}. */
    public static final int MAX_ALLOW_WRITE = 32;
    /** {@code sim}: the devices of a set. */
    public static final int SIM_DEVICES = 1000;
    /** {@code sim}: the objects of one device. */
    public static final int SIM_OBJECTS = 10_000;
    /** {@code sim} and {@code serve}: the size of a state file. */
    public static final int SIM_STATE_BYTES = 1 << 24;
    /**
     * {@code serve} with {@code state-dir}: the bytes that the writable files and the records of the logs of one device
     * may need. Three quarters of the state file, because it holds them in base64, less a part for the rest.
     */
    public static final int STATE_CONTENT_BYTES = (SIM_STATE_BYTES - (2 << 20)) / 4 * 3;
    /** {@code serve} with {@code state-dir}: the most bytes that the stored records of one log need. */
    public static final int STATE_LOG_BYTES = 1 << 18;
    /** {@code serve} with {@code state-dir}: the most bytes that one stored record of a Trend Log needs. */
    public static final int STATE_TREND_RECORD_BYTES = 32;
    /** {@code sim}: the states of one device. */
    public static final int SIM_STATES = 10_000;

    /** {@code serve}: the devices behind one gateway. */
    public static final int SERVE_DEVICES = 1000;
    /** The first wait of {@code serve} before it tries an absent BACnet/SC hub again; it doubles each time. */
    public static final Duration SERVE_HUB_RETRY = Duration.ofSeconds(1);
    /** The longest wait of {@code serve} between two tries of an absent BACnet/SC hub. */
    public static final Duration MAX_SERVE_HUB_RETRY = Duration.ofSeconds(60);
    /** {@code serve}: the objects of one device. */
    public static final int SERVE_OBJECTS = 10_000;
    /** {@code serve}: the bytes of one File object. */
    public static final int SERVE_FILE_BYTES = 1 << 20;
    /** {@code serve}: the objects that the network may create in one device. */
    public static final int SERVE_CREATED = 100;
    /** {@code serve}: the most objects that the network may create in one device. */
    public static final int MAX_SERVE_CREATED = 1000;
    /** {@code serve}: the programs that run at once, for the sources and for the writes each. */
    public static final int SERVE_SCRIPTS = 4;
    /** {@code serve}: the most programs that run at once. */
    public static final int MAX_SERVE_SCRIPTS = 64;
    /** {@code serve}: the bytes read from a program or a file. */
    public static final int SERVE_OUTPUT = 64 * 1024;
    /** {@code serve}: the fewest bytes that the output limit can be. */
    public static final int MIN_SERVE_OUTPUT = 1024;
    /** {@code serve}: the most bytes that the output limit can be. */
    public static final int MAX_SERVE_OUTPUT = 16 << 20;
    /** {@code serve}: the lines of standard input taken in one second. */
    public static final int SERVE_STDIN_LINES = 100;
    /** {@code serve}: the most lines of standard input in one second that the limit can be. */
    public static final int MAX_SERVE_STDIN_LINES = 10_000;
    /** {@code serve}: the bytes of an HTTP answer. */
    public static final int SERVE_HTTP = 1 << 20;
    /** {@code serve}: the fewest bytes that the HTTP limit can be. */
    public static final int MIN_SERVE_HTTP = 1024;
    /** {@code serve}: the most bytes that the HTTP limit can be. */
    public static final int MAX_SERVE_HTTP = 64 << 20;
    /** {@code serve}: the period of a source. */
    public static final Duration SERVE_PERIOD = Duration.ofSeconds(10);
    /** {@code serve}: the shortest period of a source. */
    public static final Duration MIN_SERVE_PERIOD = Duration.ofSeconds(1);
    /** {@code serve}: the longest period of a source. */
    public static final Duration MAX_SERVE_PERIOD = Duration.ofDays(1);
    /** {@code serve}: the longest run of an {@code exec} source. */
    public static final Duration SERVE_EXEC_TIMEOUT = Duration.ofSeconds(5);
    /** {@code serve}: the longest request of an {@code http} source. */
    public static final Duration SERVE_HTTP_TIMEOUT = Duration.ofSeconds(10);
    /** {@code serve}: the most values of {@code --metrics-allow-from}. */
    public static final int MAX_METRICS_READERS = 32;
    /** {@code serve}: the longest request of a client of {@code --metrics}. */
    public static final Duration SERVE_METRICS_TIMEOUT = Duration.ofSeconds(5);
    /** {@code serve}: the shortest timeout of a source or of {@code on-write}. */
    public static final Duration MIN_SERVE_TIMEOUT = Duration.ofMillis(100);
    /** {@code serve}: the longest timeout of a source. */
    public static final Duration MAX_SERVE_TIMEOUT = Duration.ofMinutes(10);
    /** {@code serve}: the longest run of an {@code on-write} program. */
    public static final Duration SERVE_ON_WRITE_TIMEOUT = Duration.ofSeconds(2);
    /** {@code serve}: the longest timeout of {@code on-write}; the server waits at most 60 s for a write. */
    public static final Duration MAX_SERVE_ON_WRITE_TIMEOUT = Duration.ofSeconds(55);
    /** {@code serve}: the records of one Trend Log. */
    public static final int SERVE_LOG_BUFFER = 1440;
    /** The most objects that a schedule of {@code serve} writes. */
    public static final int SERVE_SCHEDULE_TARGETS = 32;
    /** {@code serve}: the most objects that one Trend Log Multiple records. */
    public static final int SERVE_LOG_MEMBERS = 32;
    /** {@code serve}: the most recipients in each list of {@code time-master}. */
    public static final int SERVE_TIME_RECIPIENTS = 32;
    /** {@code serve}: the longest interval of {@code time-master}. */
    public static final Duration MAX_SERVE_TIME_INTERVAL = Duration.ofDays(30);
    /** {@code serve}: the most records of one Trend Log. */
    public static final int MAX_SERVE_LOG_BUFFER = 10_000;
    /** {@code serve}: the arguments of one program, the program included. */
    public static final int MAX_SERVE_ARGS = 64;
    /** {@code serve}: the characters of one argument. */
    public static final int MAX_SERVE_ARG_CHARS = 4096;
    /** {@code serve}: the characters of one line of standard input. */
    public static final int MAX_SERVE_STDIN_LINE = 64 * 1024;

    /** Default most records read by one {@code trend}. */
    public static final int TREND_RECORDS = 100_000;
    /** Largest {@code trend --limit}. */
    public static final int MAX_TREND_RECORDS = 10_000_000;
    /** Most events read from one device by {@code alarms} and {@code ack}. */
    public static final int EVENTS = 10_000;
    /** Default largest file of {@code file get} and {@code file put}, and of one file of {@code backup}. */
    public static final long FILE_BYTES = 64L << 20;
    /** Largest {@code --max-size} of the file commands. */
    public static final long MAX_FILE_BYTES = 1L << 30;
    /** Most records of a file with record access. */
    public static final int FILE_RECORDS = 1_000_000;
    /** Most entries shown by {@code audit log}. */
    public static final int AUDIT_ENTRIES = 10_000;

    /**
     * One row of the limits table.
     *
     * @param item what the limit applies to
     * @param defaultValue the default
     * @param range the range that an option or a file may set, or an empty text when it is fixed
     */
    public record Row(String item, String defaultValue, String range) {
    }

    /** The limits, in the order of the reference page. */
    public static final List<Row> ROWS = List.of(
            new Row("`--timeout` (APDU timeout)", "3s", "100ms to 60s"),
            new Row("`--retries`", "2", "0 to 10"),
            new Row("`--ttl` (foreign-device registration)", "300 s", "30 to 65535 s"),
            new Row("`discover --wait`", "3s", "1s to 60s"),
            new Row("devices in one discovery (`discover --max`)", "5000", "1 to 100000"),
            new Row("objects read for one device (`objects --max`)", "10000", "1 to 100000"),
            new Row("`watch --poll`", "10s", "1s to 1d"),
            new Row("`watch --duration`", "none: until Ctrl+C", "1s to 30d"),
            new Row("`watch --count`", "none: no limit", "1 to 1000000"),
            new Row("objects in one `watch`", "256", ""),
            new Row("points in one points file", "10000", ""),
            new Row("`ping --count`", "4", "1 to 10000"),
            new Row("site profile, points file, BACnet/SC file", "1 MiB", ""),
            new Row("cache: devices of one site", "5000", ""),
            new Row("cache: objects of one device", "10000", ""),
            new Row("cache: file size", "8 MiB", ""),
            new Row("cache: age of an entry that is used", "24h", ""),
            new Row("audit trail: file size before it turns", "10 MiB", ""),
            new Row("audit trail: old files kept", "5", ""),
            new Row("points read from one device (`ede export --max-points`)", "10000", "1 to 100000"),
            new Row("devices of an EDE set (`sim --max-devices`)", "1000", "1 to 1000"),
            new Row("objects of one device of an EDE set (`sim --max-objects`)", "10000", "1 to 10000"),
            new Row("`sim --period`", "5s", "1s to 1h"),
            new Row("`sim --duration`", "none: until Ctrl+C", "1s to 30d"),
            new Row("`sim --allow-write`, `--allow-ack`, `--allow-recipients`: addresses of each option",
                    "none: everything is refused", "1 to 32"),
            new Row("`auth-token --verify-with`: key file", "4 KiB", "fixed"),
            new Row("`sim --state-dir`, `serve` with `state-dir`: state file of one device", "16 MiB, 10000 states", ""),
            new Row("`serve`: configuration file", "1 MiB", ""),
            new Row("`serve`: devices behind one gateway", "1000", ""),
            new Row("`serve`: objects of one device", "10000", ""),
            new Row("`serve`: bytes of one File object (`file.max-size`)", "1 MiB", "1 byte to 1 MiB"),
            new Row("`serve`: objects that the network creates in one device (`object-management.max-objects`)", "100",
                    "1 to 1000"),
            new Row("`serve` with `state-dir`: writable files and log records of one device", "10.5 MiB",
                    "each Event Log counts for 256 KiB; each Trend Log and Trend Log Multiple for 32 bytes for "
                            + "each object of each record of `buffer`, at most 256 KiB"),
            new Row("`serve`: programs that run at once (`limits.scripts`), for the sources and for the writes each",
                    "4", "1 to 64"),
            new Row("`serve`: bytes read from a program or a file (`limits.output-bytes`)", "64 KiB",
                    "1 KiB to 16 MiB"),
            new Row("`serve`: bytes of an HTTP answer (`limits.http-bytes`)", "1 MiB", "1 KiB to 64 MiB"),
            new Row("`serve`: lines of standard input in one second (`limits.stdin-lines-per-second`)", "100",
                    "1 to 10000"),
            new Row("`serve`: bytes of one line of standard input", "64 KiB", ""),
            new Row("`serve`: period of a source (`every`)", "10s", "1s to 1d"),
            new Row("`serve`: run of an `exec` source (`timeout`)", "5s", "100ms to 10m"),
            new Row("`serve`: request of an `http` source (`timeout`)", "10s", "100ms to 10m"),
            new Row("`serve`: run of an `on-write` program (`timeout`)", "2s", "100ms to 55s"),
            new Row("`serve`: one request of a client of `--metrics`", "5s", ""),
            new Row("`serve`: arguments of one program", "64, each at most 4096 characters", ""),
            new Row("`serve`: records of one Trend Log or Trend Log Multiple (`log.buffer`)", "1440", "1 to 10000"),
            new Row("`serve`: log interval (`log.every`)", "1m", "1s to 1d"),
            new Row("`serve`: objects of one Trend Log Multiple (`log.objects`)", "", "1 to 32"),
            new Row("`serve`: objects that one Schedule writes (`schedule.targets`)", "", "1 to 32"),
            new Row("`serve`: interval of the time (`time-master.every`)", "", "1m to 30d"),
            new Row("`serve`: recipients of the time, in each of the two lists of `time-master`", "", "0 to 32"),
            new Row("records read by one `trend` (`--limit`)", "100000", "1 to 10000000"),
            new Row("events read from one device (`alarms`, `ack`)", "10000", ""),
            new Row("size of one file of `file get`, `file put`, `backup` and `restore` (`--max-size`)", "64 MiB",
                    "1 octet to 1 GiB"),
            new Row("records of one file with record access", "1000000", ""),
            new Row("entries shown by `audit log` (`--last`)", "100", "1 to 10000"),
            new Row("`mcp`: one message from the agent", "1 MiB", ""),
            new Row("`mcp`: the answer to one tool call; a larger result goes to a file of the state directory",
                    "256 KiB", ""),
            new Row("`mcp`: result files kept in the state directory", "20", ""),
            new Row("`mcp`: tool calls that wait or run at once", "16", ""),
            new Row("`mcp`: tool `watch` (`duration`, `count`)", "both required", "1s to 300s, 1 to 1000"),
            new Row("`mcp`: points of the tool `read_multiple`", "", "1 to 1000"),
            new Row("`mcp --allow-write`: entries of `mcp.writable` in a site profile", "", "1 to 1000"),
            new Row("`mcp --validate-each-write`: wait for the answer of the person (MCP 2025-11-25)", "5 min", ""),
            new Row("`mcp --validate-each-write`: questions that wait for the retry of the agent (MCP 2026-07-28)",
                    "16, each valid 10 min", ""),
            new Row("`bbmd run`: peers (`--peer`)", "", "0 to 127"),
            new Row("`bbmd run`: foreign devices registered at once (`--foreign-devices`)", "16", "0 to 128"),
            new Row("`bbmd run`: networks of `--allow-foreign`", "any sender", "1 to 32"),
            new Row("`bbmd run`: broadcasts forwarded each second (`--max-broadcasts`)", "100", "1 to 10000"),
            new Row("`sc hub`: nodes connected at once (`--max-connections`)", "100", "1 to 1000"),
            new Row("`sc hub`: CA certificates (`--ca`)", "", "1 to 8"),
            new Row("`sc cert`: names of one run", "", "1 to 64, each with at most 16 addresses and names"),
            new Row("`sc cert`: validity of the certificates (`--days`)", "30 days", "1 to 825 days"),
            new Row("`bbmd run`, `sc hub`, `ui`: run time (`--duration`)", "until Ctrl+C", "1s to 30d"),
            new Row("`ui`: tasks that run at the same time", "", "8; one change at a time"),
            new Row("`ui`: tasks in the list", "", "100; the oldest that ended go first"),
            new Row("`ui`: events of one task", "", "10000, and 16 MiB of text; the oldest go first"),
            new Row("`ui`: pages open at the same time", "", "4"),
            new Row("`ui`: body of a request", "", "64 KiB"),
            new Row("`ui`: changes that wait for a confirmation", "", "16, each valid 5 min"),
            new Row("`ui`: result of one task", "", "64 MiB; 128 MiB for all tasks"),
            new Row("`ui`: one upload", "", "64 MiB; 256 MiB and 2000 files for all uploads"),
            new Row("`ui`: requests of one change that the page lists", "", "2000; it always gives the total"),
            new Row("`ui`: wait for the answer to a question of a task", "", "5 min, then no"));

    private Limits() {
    }
}
