package dev.networked.server;

/** Lets a burst through, then a steady trickle. One per connection and kind of work. */
public final class RateLimiter {
    private static final double NANOS_PER_SECOND = 1e9;

    private final int burst;
    private final int perSecond;

    private double tokens;
    private long lastNanos;

    public RateLimiter(int burst, int perSecond, long nowNanos) {
        this.burst = burst;
        this.perSecond = perSecond;
        this.tokens = burst;
        this.lastNanos = nowNanos;
    }

    public synchronized boolean tryAcquire(long nowNanos) {
        double secondsSinceLast = Math.max(0L, nowNanos - this.lastNanos) / NANOS_PER_SECOND;

        this.tokens = Math.min(this.burst, this.tokens + secondsSinceLast * this.perSecond);
        this.lastNanos = nowNanos;

        if (this.tokens < 1.0) {
            return false;
        }

        this.tokens--;
        return true;
    }
}
