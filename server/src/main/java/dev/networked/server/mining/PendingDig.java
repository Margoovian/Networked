package dev.networked.server.mining;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/** A block the client has finished mining but the server considers unfinished. */
public final class PendingDig {
    /** Stops an unbreakably slow block from overflowing the tick count. */
    private static final double MAX_TICKS = 1_000_000;

    private final BlockPos pos;
    private final Block block;
    private final int startTick;
    private final int actionId;
    private final Stance stance;
    private final ItemStack tool;
    private float progressPerTick;

    /** @param progressPerTick must be positive */
    public PendingDig(BlockPos pos, Block block, int startTick, int actionId, float progressPerTick, Stance stance, ItemStack tool) {
        this.pos = pos;
        this.block = block;
        this.startTick = startTick;
        this.actionId = actionId;
        this.stance = stance;
        this.tool = tool;
        this.progressPerTick = progressPerTick;
    }

    public BlockPos pos() {
        return this.pos;
    }

    public Block block() {
        return this.block;
    }

    public Stance stance() {
        return this.stance;
    }

    public ItemStack tool() {
        return this.tool;
    }

    public int actionId() {
        return this.actionId;
    }

    /**
     * Speeds the dig up if conditions improved, for example because the player landed after a jump. It never slows down,
     * so that switching tools for the next block does not hold everything up.
     */
    public void improveSpeed(float progressPerTick) {
        this.progressPerTick = Math.max(this.progressPerTick, progressPerTick);
    }

    /** The first tick on which the block is finished, if the player was busy with other blocks until {@code freeAt}. */
    int doneAt(int freeAt) {
        // Vanilla counts the starting tick as a full tick of progress.
        return Math.max(this.startTick, freeAt) + (int) Math.clamp(Math.ceil(1.0F / this.progressPerTick), 1, MAX_TICKS) - 1;
    }
}
