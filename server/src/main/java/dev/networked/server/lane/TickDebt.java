package dev.networked.server.lane;

/** Counts how many ticks a player should have had by now, but did not get. */
public final class TickDebt {
    /** Enough for a tick of 200 ms. Whatever a longer freeze costs is lost, so that players never fast-forward. */
    private static final double MOST_TICKS = 4.5;

    /** Above 1, so that a healthy server's uneven ticks do not count as lag. */
    private static final double DUE_TICKS = 1.5;

    /** A player counts as active for this long after an action. */
    private static final long ACTIVE_NANOS = 5_000_000_000L;

    private double owed;
    private long countedUntil;
    private boolean started;
    private boolean stopped;
    private volatile long lastAction = System.nanoTime();

    /** Any thread. The player did something other than moving. */
    public void onAction(long now) {
        this.lastAction = now;
    }

    public boolean isActive(long now) {
        return now - this.lastAction < ACTIVE_NANOS;
    }

    /** Vanilla ticked the player. */
    public void onVanillaTick(long now, long nanosPerTick) {
        if (this.started) {
            this.count(now, nanosPerTick);
        } else {
            this.started = true;
            this.countedUntil = now;
        }

        this.paid();
    }

    /** Players whom vanilla has never ticked are never due: they belong to a mod, or have not finished joining. */
    public boolean isDue(long now, long nanosPerTick) {
        if (this.started) {
            this.count(now, nanosPerTick);
        }

        return this.owed >= DUE_TICKS && !this.stopped;
    }

    /** No tick is ever due again. For players who are being disconnected, which takes a moment. */
    public void stop() {
        this.stopped = true;
    }

    /** The game was paused until now, so nothing is owed for that time. */
    public void skipTo(long now) {
        this.countedUntil = now;
    }

    public void paid() {
        this.owed = Math.max(this.owed - 1, -1);
    }

    private void count(long now, long nanosPerTick) {
        double ticksPassed = (double) (now - this.countedUntil) / nanosPerTick;
        double owedWithoutLimit = this.owed + ticksPassed;

        this.owed = Math.min(owedWithoutLimit, MOST_TICKS);
        Cost.ticksLost += owedWithoutLimit - this.owed;
        this.countedUntil = now;
    }
}
