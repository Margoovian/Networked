package dev.networked.server.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ClaimLimiterTest {
    @Test
    void allowsABurstAndThenATrickle() {
        ClaimLimiter limiter = new ClaimLimiter(0L);
        assertEquals(ClaimLimiter.BURST, allowed(limiter, 0L));
        assertEquals(ClaimLimiter.PER_SECOND, allowed(limiter, 1_000_000_000L));
        assertEquals(ClaimLimiter.BURST, allowed(limiter, 3_600_000_000_000L));
    }

    private static long allowed(ClaimLimiter limiter, long now) {
        return IntStream.range(0, 10_000).filter(i -> limiter.tryAcquire(now)).count();
    }
}
