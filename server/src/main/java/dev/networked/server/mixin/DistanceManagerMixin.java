package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.lane.ChunksAhead;
import dev.networked.server.lane.ChunksAhead.Aim;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the queue of chunks where fast players are going. */
@Mixin(DistanceManager.class)
abstract class DistanceManagerMixin {
    /** Often enough for somebody who turns. */
    @Unique
    private static final int NETWORKED$REORDER_TICKS = 5;

    @Shadow
    @Final
    Long2ObjectMap<ObjectSet<ServerPlayer>> playersPerChunk;

    @Unique
    private int networked$ticks;

    @Unique
    private boolean networked$isDue;

    /** Once in every tick. */
    @Inject(method = "purgeStaleTickets", at = @At("HEAD"))
    private void networked$onTick(CallbackInfo callback) {
        this.networked$isDue |= ++this.networked$ticks % NETWORKED$REORDER_TICKS == 0;
    }

    /** Mods that load chunks in their own way may not have this, and do without it. */
    @WrapOperation(
            method = "runAllUpdates",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/DistanceManager$PlayerTicketTracker;runAllUpdates()V"),
            require = 0)
    private void networked$reorder(@Coerce Object queue, Operation<Void> runAllUpdates) {
        if (this.networked$isDue) {
            this.networked$isDue = false;
            List<Aim> aims = this.playersPerChunk.values().stream().flatMap(Collection::stream).map(ChunksAhead::aimOf).filter(Objects::nonNull).toList();
            ((ChunksAhead.Queue) queue).networked$reorder(aims);
        }

        runAllUpdates.call(queue);
    }
}
