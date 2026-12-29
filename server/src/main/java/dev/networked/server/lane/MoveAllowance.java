package dev.networked.server.lane;

/**
 * Knows how long a player could move without the server noticing.
 *
 * <p>After a freeze, all the movement of that time arrives at once. Vanilla measures it against a single tick, finds it too
 * fast and puts the player back.
 */
public final class MoveAllowance {
    private long lastTick;
    private long nanosBetweenLastTicks;
    private boolean started;

    /** Not for the extra ticks, which come in quick succession after a freeze, before the movement is handled. */
    public void onVanillaTick(long now) {
        if (this.started) {
            this.nanosBetweenLastTicks = now - this.lastTick;
        }

        this.started = true;
        this.lastTick = now;
    }

    /**
     * How many ticks of movement may be waiting. The waiting packets are handled either before the tick that ends a freeze
     * or right after it, so the time before the latest tick counts too.
     */
    public int ticks(long now, long nanosPerTick) {
        if (!this.started) {
            return 0;
        }

        long nanosSinceLastTick = now - this.lastTick;
        long longest = Math.max(nanosSinceLastTick, this.nanosBetweenLastTicks);

        return (int) (longest / nanosPerTick);
    }
}
