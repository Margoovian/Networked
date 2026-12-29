package dev.networked.server.lane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TickBudgetTest {
    private static final long MS = 1_000_000L;

    private final TickBudget budget = new TickBudget(0);

    /** Asks for a tick every 4 ms. Returns how many it got. */
    private int run(int fromMillis, int toMillis, long tickNanos) {
        int ticks = 0;
        for (long now = fromMillis; now < toMillis; now += 4) {
            this.budget.fill(now * MS);
            if (this.budget.left() > 0) {
                this.budget.spend(tickNanos);
                ticks++;
            }
        }
        return ticks;
    }

    @Test
    void cheapTicksAreNeverRefused() {
        assertEquals(2_500, this.run(4, 10_004, MS / 2));
    }

    @Test
    void onePauseOfTheWholeGameChangesNothing() {
        this.run(4, 10_004, MS / 2);
        this.budget.spend(500 * MS);
        assertEquals(2_500, this.run(10_004, 20_004, MS / 2));
    }

    @Test
    void slowTicksGetTheirShareAndNoMore() {
        this.run(4, 5_004, 20 * MS);
        long spent = this.run(5_004, 65_004, 20 * MS) * 20L;
        assertTrue(spent > 8_000 && spent < 9_200, spent + " ms of 60 s"); // 15 % is 9 s.
    }
}
