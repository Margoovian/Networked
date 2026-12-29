package dev.networked.server.lane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** Checks that {@link TickDebt} makes up for lag, and for nothing else. */
class TickDebtTest {
    private static final long MILLISECOND = 1_000_000L;
    private static final long TICK = 50 * MILLISECOND;

    private final TickDebt debt = new TickDebt();

    /** Looks for due ticks every {@code millisBetweenLooks} during vanilla ticks of the given length. */
    private int extraTicks(int seconds, int vanillaTickMillis, int millisBetweenLooks) {
        int extra = 0;

        for (long now = 0; now < seconds * 1_000L; now++) {
            if (now % vanillaTickMillis == 0) {
                this.debt.onVanillaTick(now * MILLISECOND, TICK);
            } else if (now % millisBetweenLooks == 0) {
                extra += this.payWhatIsDue(now * MILLISECOND);
            }
        }

        return extra;
    }

    /** Returns how many ticks were due. */
    private int payWhatIsDue(long now) {
        int paid = 0;

        while (this.debt.isDue(now, TICK)) {
            this.debt.paid();
            paid++;
        }

        return paid;
    }

    @Test
    void slowServerIsToppedUpTo20PerSecond() {
        // The other 50 come from vanilla.
        assertEquals(150, this.extraTicks(10, 200, 2), 3);
    }

    @Test
    void healthyServerGetsNoExtraTicks() {
        assertEquals(0, this.extraTicks(60, 50, 2));
    }

    @Test
    void unevenTicksAreNotLag() {
        Random random = new Random(1);

        for (int tick = 0; tick < 5_000; tick++) {
            long now = tick * TICK + random.nextInt(20) * MILLISECOND;
            assertFalse(this.debt.isDue(now, TICK));
            this.debt.onVanillaTick(now, TICK);
        }
    }

    @Test
    void longFreezeIsNotReplayed() {
        this.debt.onVanillaTick(0, TICK);

        assertEquals(4, this.payWhatIsDue(60_000 * MILLISECOND));
    }

    @Test
    void pausedGameOwesNothing() {
        this.debt.onVanillaTick(0, TICK);
        this.debt.skipTo(60_000 * MILLISECOND);

        assertEquals(0, this.payWhatIsDue(60_050 * MILLISECOND));
        assertEquals(4, this.payWhatIsDue(61_000 * MILLISECOND));
    }

    @Test
    void nothingIsDueOnceStopped() {
        this.debt.onVanillaTick(0, TICK);
        this.debt.stop();
        this.debt.onVanillaTick(1_000 * MILLISECOND, TICK);

        assertFalse(this.debt.isDue(2_000 * MILLISECOND, TICK));
    }

    @Test
    void playersVanillaNeverTickedAreLeftAlone() {
        assertFalse(this.debt.isDue(60_000 * MILLISECOND, TICK));
    }

    @Test
    void playersAreActiveForAWhileAfterAnAction() {
        long now = System.nanoTime();
        this.debt.onAction(now);

        assertTrue(this.debt.isActive(now + 4_000 * MILLISECOND));
        assertFalse(this.debt.isActive(now + 6_000 * MILLISECOND));
    }
}
