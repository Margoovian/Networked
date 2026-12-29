package dev.networked.server.lane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class TickDebtTest {
    private static final long MS = 1_000_000L;
    private static final long TICK = 50 * MS;

    private final TickDebt debt = new TickDebt();

    /** Looks for due ticks every {@code lookEvery} ms during vanilla ticks of the given length. */
    private int extraTicks(int seconds, int vanillaTick, int lookEvery) {
        int extra = 0;
        for (long now = 0; now < seconds * 1_000L; now++) {
            if (now % vanillaTick == 0) {
                this.debt.onVanillaTick(now * MS, TICK);
            } else if (now % lookEvery == 0) {
                while (this.debt.isDue(now * MS, TICK)) {
                    this.debt.paid();
                    extra++;
                }
            }
        }
        return extra;
    }

    @Test
    void slowServerIsToppedUpTo20PerSecond() {
        assertEquals(150, this.extraTicks(10, 200, 2), 3); // 50 from vanilla
    }

    @Test
    void healthyServerGetsNoExtraTicks() {
        assertEquals(0, this.extraTicks(60, 50, 2));
    }

    @Test
    void unevenTicksAreNotLag() {
        Random random = new Random(1);
        for (int tick = 0; tick < 5_000; tick++) {
            long now = tick * TICK + random.nextInt(20) * MS;
            assertFalse(this.debt.isDue(now, TICK));
            this.debt.onVanillaTick(now, TICK);
        }
    }

    @Test
    void longFreezeIsNotReplayed() {
        this.debt.onVanillaTick(0, TICK);
        int extra = 0;
        while (this.debt.isDue(60_000 * MS, TICK)) {
            this.debt.paid();
            extra++;
        }
        assertEquals(4, extra);
    }

    @Test
    void playersVanillaNeverTickedAreLeftAlone() {
        assertFalse(this.debt.isDue(60_000 * MS, TICK));
    }

    @Test
    void playersAreActiveForAWhileAfterAnAction() {
        long now = System.nanoTime();
        this.debt.onAction(now);
        assertTrue(this.debt.isActive(now + 4_000 * MS));
        assertFalse(this.debt.isActive(now + 6_000 * MS));
    }
}
