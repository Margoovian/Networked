package dev.networked.server.lane;

/** Limits how much of the server's time the extra player ticks take. */
public final class TickBudget {
    /**
     * Extra ticks may take this share of the time, so that they cannot slow a struggling server down much further. Some
     * mods do a lot in each player tick.
     */
    private static final double SHARE = 0.15;

    static final long MOST_SAVED_NANOS = 50_000_000L;

    /** One tick can cost at most this many times the usual, plus a millisecond. */
    private static final int UNUSUAL = 4;
    private static final long MILLISECOND = 1_000_000L;

    /** The usual cost moves towards each new cost by one part in this many. */
    private static final int SMOOTHING = 16;

    private long left;
    private long filledUntil;
    private long usualCost;

    public TickBudget(long now) {
        this.filledUntil = now;
    }

    public void fill(long now) {
        long earned = (long) ((now - this.filledUntil) * SHARE);
        this.left = Math.min(this.left + earned, MOST_SAVED_NANOS);
        this.filledUntil = now;
    }

    public long left() {
        return this.left;
    }

    /**
     * On a weak computer, the whole game often stands still for a while: other threads need the processor, or memory is
     * cleaned up. If that happens during a player tick, it is not the tick's fault. Ticks that are always slow soon
     * count in full.
     */
    public void spend(long nanos) {
        long mostCounted = this.usualCost * UNUSUAL + MILLISECOND;
        long cost = Math.min(nanos, mostCounted);

        this.usualCost += (cost - this.usualCost) / SMOOTHING;
        this.left -= cost;
    }
}
