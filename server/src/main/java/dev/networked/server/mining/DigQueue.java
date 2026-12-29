package dev.networked.server.mining;

import java.util.ArrayDeque;
import java.util.Queue;
import org.jetbrains.annotations.Nullable;

/**
 * Blocks waiting to be finished, strictly one after another. Players dig one block at a time, so digs that overlap can
 * only come from network jitter or from a modified client, and must not finish sooner than they would back to back.
 */
public final class DigQueue {
    private final Queue<PendingDig> digs = new ArrayDeque<>();

    /** The first tick after the last finished dig. */
    private int freeAt = Integer.MIN_VALUE;

    /** The first tick on which the player could start another dig. */
    public int freeAt() {
        int tick = this.freeAt;

        for (PendingDig dig : this.digs) {
            tick = dig.doneAt(tick) + 1;
        }

        return tick;
    }

    /** How long this dig would have to wait if it were added now. */
    public int ticksUntilDone(PendingDig dig, int now) {
        return dig.doneAt(this.freeAt()) - now;
    }

    public void add(PendingDig dig) {
        this.digs.add(dig);
    }

    /** The only dig making progress, or null if none is waiting. */
    @Nullable
    public PendingDig current() {
        return this.digs.peek();
    }

    public boolean isCurrentDone(int now) {
        return this.digs.element().doneAt(this.freeAt) <= now;
    }

    /** Removes the current dig after it used up the player's time. */
    public void finishCurrent() {
        this.freeAt = this.digs.element().doneAt(this.freeAt) + 1;
        this.digs.remove();
    }

    /** Removes the current dig as if it had never been started. */
    public void dropCurrent() {
        this.digs.remove();
    }

    public void clear() {
        this.digs.clear();
        this.freeAt = Integer.MIN_VALUE;
    }
}
