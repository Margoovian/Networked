package dev.networked.server.mixin;

import dev.networked.server.lane.PlayerLane;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets players act between two entities and between two block entities, where the world is never half-way through a change.
 *
 * <p>If a performance mod has replaced one of these loops, players simply get fewer chances to act during a tick.
 */
@Mixin(Level.class)
abstract class LevelMixin {
    @Inject(method = "guardEntityTick", at = @At("RETURN"), require = 0)
    private void networked$betweenEntities(CallbackInfo callback) {
        this.networked$safePoint();
    }

    @Inject(
            method = "tickBlockEntities",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V", shift = At.Shift.AFTER),
            require = 0)
    private void networked$betweenBlockEntities(CallbackInfo callback) {
        this.networked$safePoint();
    }

    @Unique
    private void networked$safePoint() {
        if ((Object) this instanceof ServerLevel level) {
            PlayerLane.safePoint(level);
        }
    }
}
