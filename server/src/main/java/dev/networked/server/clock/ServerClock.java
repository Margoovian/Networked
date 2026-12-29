package dev.networked.server.clock;

/**
 * Counts the ticks that <em>should</em> have happened, whether or not the server kept up.
 *
 * <p>It follows the configured tick rate, so {@code /tick rate} still speeds up or slows down player actions.
 */
public final class ServerClock {
    private double ticks;
    private long lastNanos;
    private long nanosPerTick;

    public ServerClock(long nowNanos, long nanosPerTick) {
        this.lastNanos = nowNanos;
        this.nanosPerTick = nanosPerTick;
    }

    /** Call once per server tick. */
    public void advance(long nowNanos, long nanosPerTick) {
        this.ticks = this.exactTicksAt(nowNanos);
        this.lastNanos = nowNanos;
        this.nanosPerTick = nanosPerTick;
    }

    /** The tick count at a moment, which may be before or after the last {@link #advance}. */
    public int ticksAt(long nanos) {
        return (int) Math.floor(this.exactTicksAt(nanos));
    }

    private double exactTicksAt(long nanos) {
        double ticksSinceAdvance = (double) (nanos - this.lastNanos) / this.nanosPerTick;

        return this.ticks + ticksSinceAdvance;
    }
}
