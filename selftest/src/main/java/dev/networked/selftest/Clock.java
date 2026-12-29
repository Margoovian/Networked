package dev.networked.selftest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** The time that all test programs share. Separate from {@link RaceProcess}, which only a client can load. */
final class Clock {
    private static final long CLOCK_OFFSET = ChronoUnit.MICROS.between(Instant.EPOCH, Instant.now()) - System.nanoTime() / 1_000;

    private Clock() {}

    /** Microseconds, comparable between programs on one machine. */
    static long now() {
        return CLOCK_OFFSET + System.nanoTime() / 1_000;
    }
}
