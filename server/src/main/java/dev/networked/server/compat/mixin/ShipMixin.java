package dev.networked.server.compat.mixin;

import dev.networked.server.compat.Ships;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Tells passengers when their ship has moved, and hides that move from those who were already moved along.
 *
 * <p>Only the server's half of a ship, so that singleplayer clients are left alone.
 */
@Mixin(value = ServerSubLevel.class, remap = false)
abstract class ShipMixin extends SubLevel implements Ships.Voyager {
    @Unique
    private long networked$latestMove = Ships.nextMove();

    private ShipMixin(Level level, int plotX, int plotZ, Pose3d pose) {
        super(level, plotX, plotZ, pose);
    }

    /** Sable calls this right before the ship moves. */
    @Override
    public void updateLastPose() {
        super.updateLastPose();
        this.networked$latestMove = Ships.nextMove();
    }

    @Override
    public Pose3dc lastPose() {
        return Ships.hidesLastMove() ? this.logicalPose() : super.lastPose();
    }

    @Override
    public long networked$latestMove() {
        return this.networked$latestMove;
    }
}
