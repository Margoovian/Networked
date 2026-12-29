package dev.networked.server.lane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Checks that {@link TickBudget} limits slow ticks without ever holding back cheap ones. */
class TickBudgetTest {
    private static final long MILLISECOND = 1_000_000L;
    private static final long CHEAP_TICK = MILLISECOND / 2;
    private static final int SLOW_TICK_MILLIS = 20;
    private static final int MILLIS_BETWEEN_REQUESTS = 4;

    private final TickBudget budget = new TickBudget(0);

    /** Asks for a tick every 4 ms. Returns how many it got. */
    private int run(int fromMillis, int toMillis, long tickNanos) {
        int ticks = 0;

        for (long now = fromMillis; now < toMillis; now += MILLIS_BETWEEN_REQUESTS) {
            this.budget.fill(now * MILLISECOND);

            if (this.budget.left() > 0) {
                this.budget.spend(tickNanos);
                ticks++;
            }
        }

        return ticks;
    }

    @Test
    void cheapTicksAreNeverRefused() {
        assertEquals(2_500, this.run(4, 10_004, CHEAP_TICK));
    }

    @Test
    void onePauseOfTheWholeGameChangesNothing() {
        this.run(4, 10_004, CHEAP_TICK);
        this.budget.spend(500 * MILLISECOND);

        assertEquals(2_500, this.run(10_004, 20_004, CHEAP_TICK));
    }

    @Test
    void slowTicksGetTheirShareAndNoMore() {
        long slowTick = SLOW_TICK_MILLIS * MILLISECOND;
        this.run(4, 5_004, slowTick);

        long spentMillis = this.run(5_004, 65_004, slowTick) * (long) SLOW_TICK_MILLIS;

        // The share of 15 % is 9 s.
        assertTrue(spentMillis > 8_000 && spentMillis < 9_200, spentMillis + " ms of 60 s");
    }
}
