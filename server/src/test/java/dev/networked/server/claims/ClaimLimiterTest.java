package dev.networked.server.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Checks how many claims {@link ClaimLimiter} lets through at once and over time. */
class ClaimLimiterTest {
    private static final long SECOND = 1_000_000_000L;
    private static final long HOUR = 3_600 * SECOND;
    /** Far more than the limiter ever allows at once. */
    private static final int ATTEMPTS = 10_000;

    @Test
    void allowsABurstAndThenATrickle() {
        ClaimLimiter limiter = new ClaimLimiter(0L);

        assertEquals(ClaimLimiter.BURST, allowed(limiter, 0L));
        assertEquals(ClaimLimiter.PER_SECOND, allowed(limiter, SECOND));
        assertEquals(ClaimLimiter.BURST, allowed(limiter, HOUR));
    }

    private static long allowed(ClaimLimiter limiter, long now) {
        return IntStream.range(0, ATTEMPTS).filter(attempt -> limiter.tryAcquire(now)).count();
    }
}
