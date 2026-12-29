package dev.networked.server.clock;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Checks that {@link ServerClock} counts the ticks that should have happened, however slow the real ones are. */
class ServerClockTest {
    private static final long MILLISECOND = 1_000_000L;
    private static final long TICK = 50 * MILLISECOND;

    @Test
    void countsMissedTicks() {
        ServerClock clock = new ServerClock(0, TICK);

        // One slow tick
        clock.advance(200 * MILLISECOND, TICK);
        assertEquals(4, clock.ticksAt(200 * MILLISECOND));

        // Arrived before that tick began
        assertEquals(1, clock.ticksAt(50 * MILLISECOND));

        assertEquals(6, clock.ticksAt(300 * MILLISECOND));
    }

    @Test
    void changingTickRateDoesNotJump() {
        ServerClock clock = new ServerClock(0, TICK);

        // As after "/tick rate 10"
        clock.advance(1000 * MILLISECOND, 100 * MILLISECOND);

        assertEquals(20, clock.ticksAt(1000 * MILLISECOND));
        assertEquals(30, clock.ticksAt(2000 * MILLISECOND));
    }

    @Test
    void doesNotDriftOverManyTicks() {
        ServerClock clock = new ServerClock(0, TICK);
        long unevenTick = 73 * MILLISECOND;

        for (long tick = 1; tick <= 100_000; tick++) {
            clock.advance(tick * unevenTick, TICK);
        }

        assertEquals(146_000, clock.ticksAt(100_000L * unevenTick), 1);
    }
}
