package com.monindo.protocol.bacnet.cli.ui;

import com.monindo.protocol.bacnet.cli.Ascii;
import com.monindo.protocol.bacnet.cli.output.Text;
import java.io.IOException;
import java.io.Writer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The commands that the page started: each one runs on its own thread, and gives numbered events. The numbers rise over
 * all jobs, so a page that loads again goes on after the last event that it saw. Everything is bounded: the jobs that
 * run, the jobs in the list, the events and the results. Thread-safe.
 */
final class Jobs implements AutoCloseable {

    /** The most jobs that run at the same time. */
    static final int MAX_RUNNING = 8;
    /** The most jobs in the list; the oldest that ended go first. */
    static final int MAX_JOBS = 100;
    /** The most events that one job keeps; the oldest go first. */
    static final int MAX_EVENTS = 10_000;
    /** The most characters of the events that one job keeps. */
    static final int MAX_EVENT_CHARS = 16 << 20;
    /** The most characters of one line of an event. */
    static final int MAX_LINE = 8192;
    /** The most characters of one line of data, such as a notification. */
    static final int MAX_DATA_LINE = 256 * 1024;
    /** The most characters of the result of one job. */
    static final int MAX_RESULT = 64 << 20;
    /** The most characters of all results together; the oldest go first. */
    static final long MAX_RESULTS = 128L << 20;
    /** The most characters that a job of events keeps for a download. */
    static final int MAX_LINES = 16 << 20;
    /** How long a job that reads has to end after its stop actions, before its thread is interrupted. */
    static final long GRACE_MILLIS = 500;
    /** The same for a job that changes a device or runs a service: it puts back what it changed first. */
    static final long LONG_GRACE_MILLIS = 10_000;
    /** How long a question waits for the person; then the answer is no. */
    static final long ASK_MILLIS = 5 * 60_000L;
    /** The least time between two events of the progress of one job. */
    private static final long PROGRESS_NANOS = 250_000_000L;
    /** How long {@link #close()} waits for the jobs, in seconds. */
    static final int CLOSE_SECONDS = 10;

    /** The work of a job. */
    @FunctionalInterface
    interface Work {
        /**
         * Runs the command.
         *
         * @param out the standard output
         * @param err the error output
         * @param io the rest of what a job gives to a command
         * @return the exit code
         */
        int run(Writer out, Writer err, Io io);
    }

    /** What a job gives to its command, with the outputs. */
    interface Io {
        /** Where the command registers its stop actions. */
        StopActions stops();

        /** Shows the progress. */
        void progress(String what, int done, int total);

        /**
         * Asks the person, and waits.
         *
         * @param question what the page shows: its {@code kind} is {@code confirm} or {@code password}
         * @param expected what the person must type, or {@code null}
         * @return the answer, or empty when the time is over or the job stops
         * @throws InterruptedException if the job is interrupted
         */
        Optional<Answer> ask(Map<String, Object> question, String expected) throws InterruptedException;
    }

    /**
     * An answer.
     *
     * @param yes whether the person confirmed
     * @param secret the password, which the caller clears, or {@code null}
     */
    record Answer(boolean yes, char[] secret) {
    }

    /** What an answer did. */
    enum Answered {
        /** The command got it. */
        TAKEN,
        /** The person typed another name: the question still waits. */
        NOT_THE_NAME,
        /** No such question waits. */
        GONE
    }

    /**
     * An event.
     *
     * @param id its number
     * @param data what the page gets
     */
    record Event(long id, Map<String, Object> data) {
    }

    /** The stop actions of one job. */
    static final class StopActions {
        private final Map<Object, Runnable> actions = new LinkedHashMap<>();

        /** Registers an action. The result removes it. */
        synchronized Runnable register(String name, Runnable action) {
            Object key = new Object();
            actions.put(key, action);
            return () -> remove(key);
        }

        private synchronized void remove(Object key) {
            actions.remove(key);
        }

        private synchronized List<Runnable> all() {
            return List.copyOf(actions.values());
        }
    }

    /** One job. The lock of {@link Jobs} guards its fields. */
    private static final class Job {
        private final String id;
        private final Operations.Call call;
        private final String shown;
        private final Object arguments;
        private final Instant started;
        private final StopActions stops = new StopActions();
        private final TreeMap<Long, Event> events = new TreeMap<>();
        private final Thread thread;
        private long chars;
        private long dropped;
        private String state = "running";
        private Integer code;
        private Instant ended;
        private String result;
        private List<Map<String, Object>> files = List.of();
        private Map<String, Object> progress;
        private long progressAt;
        private Map<String, Object> question;
        private String questionId;
        private String expected;
        private Answer answer;

        private Job(String id, Operations.Call call, String shown, Object arguments, Instant started, Consumer<Job> body) {
            this.id = id;
            this.call = call;
            this.shown = shown;
            this.arguments = arguments;
            this.started = started;
            this.thread = Thread.ofPlatform().daemon().name("bacnet-ui-job-" + id).unstarted(() -> body.accept(this));
        }

        private boolean active() {
            return ended == null;
        }
    }

    private final Clock clock;
    private final Function<String, List<Map<String, Object>>> files;
    private final Consumer<String> forget;
    private final long askMillis;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private long lastEvent;
    private long lastJob;
    private long lastQuestion;
    private boolean closed;

    /**
     * The jobs of one run.
     *
     * @param clock the clock of the times to show
     * @param files gives the files that a job wrote, by its identifier
     * @param forget gets the identifier of a job that leaves the list
     * @param askMillis how long a question waits
     */
    Jobs(Clock clock, Function<String, List<Map<String, Object>>> files, Consumer<String> forget, long askMillis) {
        this.clock = clock;
        this.files = files;
        this.forget = forget;
        this.askMillis = askMillis;
    }

    /** A new identifier, for the files of a job before its start. */
    synchronized String nextId() {
        return Long.toString(++lastJob);
    }

    /**
     * Starts a job.
     *
     * @param id its identifier, from {@link #nextId()}
     * @param call the checked call
     * @param shown the command as a person types it
     * @param arguments the arguments of the page, to show again
     * @param work runs the command
     * @return the job as the page sees it, or empty when {@link #MAX_RUNNING} jobs run
     */
    synchronized Optional<Map<String, Object>> start(String id, Operations.Call call, String shown, Object arguments,
            Work work) {
        if (closed || jobs.values().stream().filter(Job::active).count() >= MAX_RUNNING) {
            return Optional.empty();
        }
        Job job = new Job(id, call, shown, arguments, clock.instant(),
                j -> run(j, work));
        jobs.put(job.id, job);
        evict(jobs.values());
        event(job, "start", summary(job));
        job.thread.start();
        return Optional.of(summary(job));
    }

    private void run(Job job, Work work) {
        boolean lines = job.call.operation().lines();
        Captured out = new Captured(lines ? MAX_LINES : MAX_RESULT);
        Writer to = lines ? new Tee(out, new Lines(line -> line(job, line), MAX_DATA_LINE)) : out;
        Lines err = new Lines(line -> note(job, line), MAX_LINE);
        int code;
        try {
            code = work.run(to, err, io(job));
        } catch (RuntimeException e) {
            err.write("bacnet: internal error: " + Text.oneLine(String.valueOf(e)) + "\n");
            code = 1;
        }
        err.close();
        if (lines && out.overflow()) {
            note(job, "the download has the first " + (MAX_LINES >> 20) + " MiB only");
        } else if (out.overflow()) {
            note(job, "the result is over " + (MAX_RESULT >> 20) + " MiB: ask for less");
        }
        List<Map<String, Object>> written = files.apply(job.id);
        synchronized (this) {
            job.files = written;
            job.progress = null;
            job.code = code;
            job.ended = clock.instant();
            job.state = job.state.equals("stopping") ? "stopped" : "done";
            job.result = out.overflow() && !lines ? null : out.toString();
            long total = 0;
            List<Job> newest = new ArrayList<>(jobs.values()).reversed();
            for (Job j : newest) {
                total += j.result == null ? 0 : j.result.length();
                if (total > MAX_RESULTS && j != job) {
                    j.result = null;
                }
            }
            event(job, "end", summary(job));
        }
    }

    private synchronized void note(Job job, String line) {
        event(job, "note", line);
    }

    private synchronized void line(Job job, String line) {
        event(job, "line", line);
    }

    private Io io(Job job) {
        return new Io() {
            @Override
            public StopActions stops() {
                return job.stops;
            }

            @Override
            public void progress(String what, int done, int total) {
                Jobs.this.progress(job, what, done, total);
            }

            @Override
            public Optional<Answer> ask(Map<String, Object> question, String expected) throws InterruptedException {
                return Jobs.this.ask(job, question, expected);
            }
        };
    }

    private synchronized void progress(Job job, String what, int done, int total) {
        long now = System.nanoTime();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("what", what);
        m.put("done", done);
        m.put("total", total);
        boolean first = job.progress == null;
        job.progress = m;
        if (first || now - job.progressAt >= PROGRESS_NANOS) {
            job.progressAt = now;
            event(job, "progress", m);
        }
    }

    private synchronized Optional<Answer> ask(Job job, Map<String, Object> question, String expected)
            throws InterruptedException {
        if (!job.state.equals("running")) {
            return Optional.empty();
        }
        job.questionId = Long.toString(++lastQuestion);
        job.question = question;
        job.expected = expected;
        job.answer = null;
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(askMillis);
        event(job, "ask", summary(job));
        try {
            while (job.answer == null && job.state.equals("running")) {
                long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
                if (left <= 0) {
                    note(job, "no answer in " + TimeUnit.MILLISECONDS.toMinutes(askMillis) + " min: the answer is no");
                    break;
                }
                wait(left);
            }
            return Optional.ofNullable(job.answer);
        } finally {
            job.answer = null;
            job.question = null;
            job.expected = null;
            job.questionId = null;
            event(job, "state", summary(job));
        }
    }

    /**
     * The question that a job asks.
     *
     * @param id the job
     * @return what the page shows, or empty when the job asks nothing
     */
    synchronized Optional<Map<String, Object>> question(String id) {
        Job job = jobs.get(id);
        if (job == null || job.question == null) {
            return Optional.empty();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ask", job.questionId);
        m.putAll(job.question);
        m.put("type", job.expected);
        return Optional.of(m);
    }

    /**
     * Gives the answer of the person to a question.
     *
     * @param id the job
     * @param ask the identifier of the question
     * @param kind the kind of question that this answers
     * @param typed what the person typed, or {@code null}
     * @param given the answer
     * @return what it did
     */
    synchronized Answered answer(Object id, Object ask, String kind, Object typed, Answer given) {
        Job job = id instanceof String s ? jobs.get(s) : null;
        if (job == null || job.question == null || job.answer != null || !job.questionId.equals(ask)
                || !kind.equals(job.question.get("kind"))) {
            return Answered.GONE;
        }
        if (given.yes() && job.expected != null && !(typed instanceof String t && job.expected.equals(t.strip()))) {
            return Answered.NOT_THE_NAME;
        }
        job.answer = given;
        notifyAll();
        return Answered.TAKEN;
    }

    private void event(Job job, String type, Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("job", job.id);
        m.put("type", type);
        m.put("data", data);
        Event e = new Event(++lastEvent, m);
        job.events.put(e.id(), e);
        job.chars += length(e);
        while (job.events.size() > MAX_EVENTS || job.chars > MAX_EVENT_CHARS) {
            job.chars -= length(job.events.pollFirstEntry().getValue());
            job.dropped++;
        }
        notifyAll();
    }

    private static long length(Event e) {
        return e.data().get("data") instanceof String s ? s.length() : 256;
    }

    private void evict(Collection<Job> all) {
        int over = all.size() - MAX_JOBS;
        for (Iterator<Job> i = all.iterator(); over > 0 && i.hasNext();) {
            Job j = i.next();
            if (!j.active()) {
                i.remove();
                over--;
                forget.accept(j.id);
            }
        }
    }

    private static Map<String, Object> summary(Job job) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", job.id);
        m.put("operation", job.call.operation().name());
        m.put("arguments", job.arguments);
        m.put("command", job.shown);
        m.put("mode", Ascii.lower(job.call.operation().mode().name()));
        m.put("format", job.call.format());
        m.put("lines", job.call.operation().lines());
        m.put("state", job.state);
        m.put("started", job.started.toString());
        m.put("ended", job.ended == null ? null : job.ended.toString());
        m.put("code", job.code);
        m.put("dropped", job.dropped);
        m.put("first", job.events.isEmpty() ? null : job.events.firstKey());
        m.put("asks", job.question == null ? null : job.question.get("kind"));
        m.put("progress", job.progress);
        m.put("files", job.files);
        return m;
    }

    /** The jobs, the oldest first, and the number of the last event. */
    synchronized Map<String, Object> list() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lastEvent", lastEvent);
        m.put("jobs", jobs.values().stream().map(Jobs::summary).toList());
        return m;
    }

    /**
     * What a job wrote on its standard output, with what the page needs to show it.
     *
     * @param operation the name of the operation
     * @param format the output format, or empty
     * @param text the text
     */
    record Output(String operation, String format, String text) {
    }

    /** The output of a job, or empty as for {@link #result}. */
    synchronized Optional<Output> output(String id) {
        return result(id).map(t -> new Output(jobs.get(id).call.operation().name(), jobs.get(id).call.format(), t));
    }

    /**
     * What a job wrote on its standard output.
     *
     * @param id the job
     * @return the text, or empty when the job is unknown, runs, or its result is not kept any more
     */
    synchronized Optional<String> result(String id) {
        return Optional.ofNullable(jobs.get(id)).map(j -> j.result);
    }

    /**
     * Asks a job to stop, as Ctrl+C does for a command: its stop actions run, then its thread is interrupted if it does
     * not end. Returns at once.
     *
     * @param id the job
     * @return whether the job was running
     */
    synchronized boolean cancel(String id) {
        Job job = jobs.get(id);
        if (job == null || !job.state.equals("running")) {
            return false;
        }
        job.state = "stopping";
        event(job, "state", summary(job));
        Thread.ofPlatform().daemon().name("bacnet-ui-stop-" + job.id).start(() -> stop(job));
        return true;
    }

    private void stop(Job job) {
        for (Runnable a : job.stops.all()) {
            try {
                a.run();
            } catch (RuntimeException e) {
                note(job, "warning: a stop action failed: " + Text.oneLine(String.valueOf(e.getMessage())));
            }
        }
        try {
            job.thread.join(job.call.operation().mode() == Operations.Mode.READ ? GRACE_MILLIS : LONG_GRACE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        job.thread.interrupt();
    }

    /**
     * The events after a number, over all jobs.
     *
     * @param after the last number that the page has
     * @param most the most events
     * @param millis how long to wait for one
     * @return the events in order; none when the time is over or the jobs closed
     * @throws InterruptedException if the thread is interrupted
     */
    synchronized List<Event> after(long after, int most, long millis) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (lastEvent <= after && !closed) {
            long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (left <= 0) {
                return List.of();
            }
            wait(left);
        }
        return jobs.values().stream().flatMap(j -> j.events.tailMap(after, false).values().stream().limit(most))
                .sorted(Comparator.comparingLong(Event::id)).limit(most).toList();
    }

    /** Whether the jobs are closed: no new event comes. */
    synchronized boolean closed() {
        return closed;
    }

    /** Stops every job, and waits for them, for {@value #CLOSE_SECONDS} s at most. Idempotent. */
    @Override
    public void close() {
        List<Job> active;
        synchronized (this) {
            active = jobs.values().stream().filter(Job::active).toList();
            active.forEach(j -> cancel(j.id));
            closed = true;
            notifyAll();
        }
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(CLOSE_SECONDS);
        try {
            for (Job j : active) {
                j.thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Keeps a text up to a limit. */
    static final class Captured extends Writer {
        private final StringBuilder sb = new StringBuilder();
        private final int max;
        private boolean overflow;

        Captured(int max) {
            this.max = max;
        }

        @Override
        public synchronized void write(char[] c, int off, int len) {
            int room = Math.min(len, max - sb.length());
            overflow |= room < len;
            sb.append(c, off, room);
        }

        @Override
        public void flush() {
            // Nothing to flush: the text is in memory.
        }

        @Override
        public void close() {
            // The text stays.
        }

        synchronized boolean overflow() {
            return overflow;
        }

        @Override
        public synchronized String toString() {
            return sb.toString();
        }
    }

    /** Writes to two writers. */
    private static final class Tee extends Writer {
        private final Writer first;
        private final Writer second;

        Tee(Writer first, Writer second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public void write(char[] c, int off, int len) throws IOException {
            first.write(c, off, len);
            second.write(c, off, len);
        }

        @Override
        public void flush() throws IOException {
            first.flush();
            second.flush();
        }

        @Override
        public void close() throws IOException {
            first.close();
            second.close();
        }
    }

    /** Gives each line as it comes; a long line is cut. */
    static final class Lines extends Writer {
        private final StringBuilder line = new StringBuilder();
        private final Consumer<String> to;
        private final int max;

        Lines(Consumer<String> to, int max) {
            this.to = to;
            this.max = max;
        }

        @Override
        public synchronized void write(char[] c, int off, int len) {
            for (int i = off; i < off + len; i++) {
                if (c[i] == '\n') {
                    end();
                } else if (c[i] != '\r' && line.length() < max) {
                    line.append(c[i]);
                }
            }
        }

        @Override
        public synchronized void write(String s) {
            write(s.toCharArray(), 0, s.length());
        }

        private void end() {
            if (!line.isEmpty()) {
                to.accept(line.toString());
                line.setLength(0);
            }
        }

        @Override
        public void flush() {
            // A line goes at its end.
        }

        @Override
        public synchronized void close() {
            end();
        }
    }
}
