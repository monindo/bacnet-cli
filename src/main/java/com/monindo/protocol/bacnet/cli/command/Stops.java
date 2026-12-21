package com.monindo.protocol.bacnet.cli.command;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The stop of a command that runs until Ctrl+C or SIGTERM. The process ends when its shutdown hooks return: a hook
 * that only wakes the command could end the process before the command writes its last event. The hook waits for
 * the end of the command, for {@value #MAX_WAIT_SECONDS} seconds at most.
 */
final class Stops {

    /** The longest time that a shutdown hook waits for the end of its command, in seconds. */
    static final int MAX_WAIT_SECONDS = 10;

    private Stops() {
    }

    /**
     * Waits until the command counts down {@code ended}, or {@value #MAX_WAIT_SECONDS} seconds.
     *
     * @param ended counted down by the command after its last event and its closes
     * @return whether the command ended in time
     */
    static boolean awaitEnd(CountDownLatch ended) {
        try {
            return ended.await(MAX_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
