package dev.networked.server.claims;

/** Lets a burst of claims through, then a steady trickle. One per connection. */
final class ClaimLimiter {
    /** Enough to walk into the contents of several broken chests. */
    static final int BURST = 256;
    static final int PER_SECOND = 100;

    private double tokens = BURST;
    private long lastNanos;

    ClaimLimiter(long nowNanos) {
        this.lastNanos = nowNanos;
    }

    synchronized boolean tryAcquire(long nowNanos) {
        double seconds = Math.max(0L, nowNanos - this.lastNanos) / 1e9;
        this.tokens = Math.min(BURST, this.tokens + seconds * PER_SECOND);
        this.lastNanos = nowNanos;
        if (this.tokens < 1.0) {
            return false;
        }
        this.tokens--;
        return true;
    }
}
