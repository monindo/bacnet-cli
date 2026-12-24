package com.monindo.protocol.bacnet.cli;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/** The platform threads that the CLI starts for its own executors. */
public final class Threads {

    private Threads() {
    }

    /**
     * Makes daemon threads of one name, so that they never keep the process alive.
     *
     * @param name the name of each thread
     * @return the factory
     */
    public static ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    /**
     * Waits up to one second for an executor that was shut down, then interrupts what still runs.
     *
     * @param executor the executor
     */
    public static void await(ExecutorService executor) {
        try {
            if (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
