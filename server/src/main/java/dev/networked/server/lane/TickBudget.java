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

    private long left;
    private long filledUntil;
    private long usualCost;

    public TickBudget(long now) {
        this.filledUntil = now;
    }

    public void fill(long now) {
        this.left = Math.min(this.left + (long) ((now - this.filledUntil) * SHARE), MOST_SAVED_NANOS);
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
        long cost = Math.min(nanos, this.usualCost * UNUSUAL + MILLISECOND);
        this.usualCost += (cost - this.usualCost) / 16;
        this.left -= cost;
    }
}
