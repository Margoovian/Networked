package dev.networked.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Checks how much {@link RateLimiter} lets through at once and over time. */
class RateLimiterTest {
    private static final long SECOND = 1_000_000_000L;
    private static final long HOUR = 3_600 * SECOND;
    private static final int BURST = 256;
    private static final int PER_SECOND = 100;

    /** Far more than the limiter ever allows at once. */
    private static final int ATTEMPTS = 10_000;

    @Test
    void allowsABurstAndThenATrickle() {
        RateLimiter limiter = new RateLimiter(BURST, PER_SECOND, 0L);

        assertEquals(BURST, allowed(limiter, 0L));
        assertEquals(PER_SECOND, allowed(limiter, SECOND));
        assertEquals(BURST, allowed(limiter, HOUR));
    }

    private static long allowed(RateLimiter limiter, long now) {
        return IntStream.range(0, ATTEMPTS).filter(attempt -> limiter.tryAcquire(now)).count();
    }
}
