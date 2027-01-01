package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.networked.server.lane.ChunksAhead;
import dev.networked.server.lane.ChunksAhead.Aim;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Puts the chunks that fast players are about to reach first in vanilla's queue. */
@Mixin(targets = "net.minecraft.server.level.DistanceManager$PlayerTicketTracker")
abstract class PlayerTicketTrackerMixin implements ChunksAhead.Queue {
    @Shadow
    private int viewDistance;

    /** Vanilla only looks at the place of these again. */
    @Shadow
    @Final
    private LongSet toUpdate;

    @Unique
    private List<Aim> networked$aims = List.of();

    @Override
    public void networked$reorder(List<Aim> aims) {
        // Also for those who stopped or went elsewhere.
        this.networked$updateAround(this.networked$aims);
        this.networked$updateAround(aims);
        this.networked$aims = aims;
    }

    @Unique
    private void networked$updateAround(List<Aim> aims) {
        for (Aim aim : aims) {
            ChunkPos.rangeClosed(aim.center(), this.viewDistance).forEach(chunk -> this.toUpdate.add(chunk.toLong()));
        }
    }

    @ModifyExpressionValue(
            method = "runAllUpdates",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/DistanceManager$PlayerTicketTracker;getLevel(J)I"),
            require = 0)
    private int networked$place(int distance, @Local(ordinal = 0) long chunk) {
        // Further away, vanilla does not want the chunk at all, and it decides that by this number.
        boolean isInView = distance <= this.viewDistance;

        if (!isInView || this.networked$aims.isEmpty()) {
            return distance;
        }

        return Math.min(ChunksAhead.place(new ChunkPos(chunk), distance, this.networked$aims), this.viewDistance);
    }
}
