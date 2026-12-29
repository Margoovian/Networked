package dev.networked.server.clock;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ServerClockTest {
    private static final long MS = 1_000_000L;

    @Test
    void countsMissedTicks() {
        ServerClock clock = new ServerClock(0, 50 * MS);
        clock.advance(200 * MS, 50 * MS); // One slow tick
        assertEquals(4, clock.ticksAt(200 * MS));
        assertEquals(1, clock.ticksAt(50 * MS)); // Arrived before that tick began
        assertEquals(6, clock.ticksAt(300 * MS));
    }

    @Test
    void changingTickRateDoesNotJump() {
        ServerClock clock = new ServerClock(0, 50 * MS);
        clock.advance(1000 * MS, 100 * MS); // /tick rate 10
        assertEquals(20, clock.ticksAt(1000 * MS));
        assertEquals(30, clock.ticksAt(2000 * MS));
    }

    @Test
    void doesNotDriftOverManyTicks() {
        ServerClock clock = new ServerClock(0, 50 * MS);
        for (long t = 1; t <= 100_000; t++) {
            clock.advance(t * 73 * MS, 50 * MS);
        }
        assertEquals(146_000, clock.ticksAt(100_000L * 73 * MS), 1);
    }
}
