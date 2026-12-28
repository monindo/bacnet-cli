package com.monindo.protocol.bacnet.cli.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The limits of the jobs: events, results, the list, and the stop. */
class JobsTest {

    private final List<String> forgotten = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Jobs jobs = new Jobs(Clock.systemUTC(), id -> List.of(Map.of("name", "of-" + id)),
            forgotten::add, 300);

    @AfterEach
    void close() {
        jobs.close();
    }

    private String start(Jobs.Work work) {
        Operations.Call c = Operations.call(Operations.find("discover").orElseThrow(), null, null);
        return (String) jobs.start(jobs.nextId(), c, "bacnet discover", null, work).orElseThrow().get("id");
    }

    private Map<?, ?> ended(String id) throws InterruptedException {
        for (int i = 0; i < 1000; i++) {
            for (Object o : (List<?>) jobs.list().get("jobs")) {
                Map<?, ?> j = (Map<?, ?>) o;
                if (j.get("id").equals(id) && j.get("ended") != null) {
                    return j;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("the job does not end");
    }

    private static void write(Writer w, String s) {
        try {
            w.write(s);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aJobKeepsItsLastEventsOnly() throws Exception {
        String id = start((out, err, io) -> {
            for (int i = 0; i < Jobs.MAX_EVENTS + 50; i++) {
                write(err, "line " + i + "\n");
            }
            write(err, "x".repeat(Jobs.MAX_LINE + 100) + "\r\nno end");
            return 3;
        });
        assertThat(ended(id).get("code")).isEqualTo(3);
        assertThat((Long) ended(id).get("dropped")).isPositive();
        List<Jobs.Event> all = jobs.after(0, 100_000, 0);
        assertThat(all).hasSize(Jobs.MAX_EVENTS).isSortedAccordingTo((a, b) -> Long.compare(a.id(), b.id()));
        assertThat(all.get(all.size() - 3).data().get("data")).asString().hasSize(Jobs.MAX_LINE);
        assertThat(all.get(all.size() - 2).data()).containsEntry("data", "no end");
        assertThat(jobs.after(0, 10, 0)).hasSize(10);
        assertThat(jobs.after(all.get(all.size() - 1).id(), 10, 20)).isEmpty();
    }

    @Test
    void aJobThatFailsAndAResultThatIsTooLongGiveAMessage() throws Exception {
        String broken = start((out, err, io) -> {
            throw new IllegalStateException("broken");
        });
        assertThat(ended(broken).get("code")).isEqualTo(1);
        String large = start((out, err, io) -> {
            String mib = "x".repeat(1 << 20);
            for (int i = 0; i <= Jobs.MAX_RESULT >> 20; i++) {
                write(out, mib);
            }
            return 0;
        });
        ended(large);
        assertThat(jobs.result(large)).isEmpty();
        assertThat(jobs.after(0, 100, 0)).extracting(e -> String.valueOf(e.data().get("data")))
                .anyMatch(d -> d.contains("internal error") && d.contains("broken"))
                .anyMatch(d -> d.contains("the result is over 64 MiB"));
    }

    @Test
    void theListKeepsTheNewestJobs() throws Exception {
        String last = "";
        for (int i = 0; i < Jobs.MAX_JOBS + 5; i++) {
            last = start((out, err, io) -> 0);
            ended(last);
        }
        List<?> list = (List<?>) jobs.list().get("jobs");
        assertThat(list).hasSize(Jobs.MAX_JOBS);
        assertThat(((Map<?, ?>) list.get(list.size() - 1)).get("id")).isEqualTo(last);
        assertThat(jobs.result("1")).isEmpty();
        assertThat(forgotten).containsExactly("1", "2", "3", "4", "5");
        assertThat(((Map<?, ?>) list.get(0)).get("files")).isEqualTo(List.of(Map.of("name", "of-6")));
    }

    @Test
    void aStopRunsTheActionsThenInterrupts() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch action = new CountDownLatch(1);
        CountDownLatch removed = new CountDownLatch(1);
        String id = start((out, err, io) -> {
            io.stops().register("gone", removed::countDown).run();
            io.stops().register("bad", () -> {
                throw new IllegalStateException("bad action");
            });
            io.stops().register("stop", action::countDown);
            started.countDown();
            try {
                new CountDownLatch(1).await();
                return 0;
            } catch (InterruptedException e) {
                return 130;
            }
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(jobs.cancel(id)).isTrue();
        assertThat(jobs.cancel(id)).isFalse();
        assertThat(jobs.cancel("999")).isFalse();
        assertThat(ended(id).get("state")).isEqualTo("stopped");
        assertThat(ended(id).get("code")).isEqualTo(130);
        assertThat(action.getCount()).isZero();
        assertThat(removed.getCount()).isEqualTo(1);
        assertThat(jobs.after(0, 100, 0)).extracting(e -> String.valueOf(e.data().get("data")))
                .anyMatch(d -> d.contains("bad action"));
    }

    @Test
    void theCloseStopsTheJobsAndRefusesNewOnes() {
        start((out, err, io) -> {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                return 130;
            }
            return 0;
        });
        jobs.close();
        assertThat(jobs.closed()).isTrue();
        assertThat(jobs.start(jobs.nextId(), Operations.call(Operations.find("discover").orElseThrow(), null, null),
                "bacnet discover", null, (out, err, io) -> 0)).isEmpty();
    }

    private Map<String, Object> question(String id) throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            var q = jobs.question(id);
            if (q.isPresent()) {
                return q.get();
            }
            Thread.sleep(2);
        }
        throw new AssertionError("the job asks nothing");
    }

    private String asks(Map<String, Object> question, String expected) {
        return start((out, err, io) -> {
            try {
                write(out, String.valueOf(io.ask(question, expected).map(Jobs.Answer::yes)));
                return 0;
            } catch (InterruptedException e) {
                return 130;
            }
        });
    }

    @Test
    void aQuestionWaitsForItsAnswer() throws Exception {
        Jobs.Answer yes = new Jobs.Answer(true, null);
        String id = asks(Map.of("kind", "confirm", "question", "Send?"), "6001");
        Map<String, Object> q = question(id);
        assertThat(q).containsEntry("question", "Send?").containsEntry("type", "6001");
        Object ask = q.get("ask");
        assertThat(jobs.answer(id, "0", "confirm", "6001", yes)).isEqualTo(Jobs.Answered.GONE);
        assertThat(jobs.answer(id, ask, "password", "6001", yes)).isEqualTo(Jobs.Answered.GONE);
        assertThat(jobs.answer("99", ask, "confirm", "6001", yes)).isEqualTo(Jobs.Answered.GONE);
        assertThat(jobs.answer(id, ask, "confirm", "6002", yes)).isEqualTo(Jobs.Answered.NOT_THE_NAME);
        assertThat(jobs.answer(id, ask, "confirm", null, yes)).isEqualTo(Jobs.Answered.NOT_THE_NAME);
        assertThat(jobs.answer(id, ask, "confirm", " 6001 ", yes)).isEqualTo(Jobs.Answered.TAKEN);
        ended(id);
        assertThat(jobs.output(id).orElseThrow().text()).isEqualTo("Optional[true]");
        assertThat(jobs.answer(id, ask, "confirm", "6001", yes)).isEqualTo(Jobs.Answered.GONE);
        String no = asks(Map.of("kind", "confirm"), "6001");
        jobs.answer(no, question(no).get("ask"), "confirm", null, new Jobs.Answer(false, null));
        ended(no);
        assertThat(jobs.result(no)).contains("Optional[false]");
    }

    @Test
    void noAnswerIsNoAndAStopEndsTheQuestion() throws Exception {
        String late = asks(Map.of("kind", "confirm"), null);
        ended(late);
        assertThat(jobs.result(late)).contains("Optional.empty");
        String stopped = asks(Map.of("kind", "confirm"), null);
        question(stopped);
        jobs.cancel(stopped);
        ended(stopped);
        assertThat(jobs.result(stopped)).contains("Optional.empty");
        assertThat(jobs.question(stopped)).isEmpty();
    }

    @Test
    void theLinesOfAJobOfEventsAreEventsAndADownload() throws Exception {
        Operations.Call c = Operations.call(Operations.find("listen").orElseThrow(), null, null);
        String id = (String) jobs.start(jobs.nextId(), c, "bacnet listen", null, (out, err, io) -> {
            write(out, "{\"a\":1}\n{\"a\":2}\n");
            io.progress("device", 1, 3);
            return 0;
        }).orElseThrow().get("id");
        ended(id);
        assertThat(jobs.after(0, 100, 0)).extracting(e -> e.data().get("type"))
                .containsExactly("start", "line", "line", "progress", "end");
        assertThat(jobs.result(id)).contains("{\"a\":1}\n{\"a\":2}\n");
    }
}
