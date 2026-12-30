package dev.networked.server.lane;

import dev.networked.server.ServerConfig;
import java.util.ArrayDeque;
import java.util.Queue;
import org.jetbrains.annotations.Nullable;

/**
 * What a player does while the chunk that they move into is not ready.
 *
 * <p>Vanilla stops the whole server until such a chunk is there. Here only this player waits, and does everything in the same
 * order as soon as it is. Their client goes on over the missing chunk meanwhile. Server thread only.
 */
public final class HeldPackets {
    private final Queue<LaneTask> tasks = new ArrayDeque<>();

    /** The movement that everything else waits for. */
    @Nullable
    private LaneTask blocked;

    private long blockedSince;

    /** When the first of them was held, or 0 if nothing has been held since the last tick. */
    private long heldSince;

    public boolean isEmpty() {
        return this.tasks.isEmpty();
    }

    /** Called at the start of every tick of the player's connection, after which movement is measured anew. */
    public void onTick() {
        if (this.isEmpty()) {
            this.heldSince = 0;
        }
    }

    /** How many ticks of movement may arrive at once because they were held. */
    public int ticksHeld(long now, long nanosPerTick) {
        return this.heldSince == 0 ? 0 : (int) ((now - this.heldSince) / nanosPerTick);
    }

    /** Whether the task has to wait. Then it is kept, and must be tried again later. */
    boolean holds(LaneTask task) {
        boolean isNext = this.tasks.isEmpty() || this.tasks.peek() == task;

        if (isNext && this.canRun(task)) {
            this.tasks.poll();
            return false;
        }

        if (!task.isHeld()) {
            if (this.heldSince == 0) {
                this.heldSince = System.nanoTime();
            }

            task.markHeld();
            this.tasks.add(task);
        }

        return true;
    }

    private boolean canRun(LaneTask task) {
        if (!ServerConfig.HOLD_AT_MISSING_CHUNKS.get() || Destination.prepare(task.sender, task.packet)) {
            return true;
        }

        long now = System.nanoTime();

        if (this.blocked != task) {
            this.blocked = task;
            this.blockedSince = now;
        }

        return now - this.blockedSince > Arrival.LONGEST_WAIT_NANOS;
    }
}
