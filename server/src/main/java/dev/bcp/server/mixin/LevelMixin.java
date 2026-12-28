package dev.bcp.server.mixin;

import dev.bcp.server.lane.PlayerLane;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** If a performance mod has replaced one of these loops, players simply get fewer chances to act during a tick. */
@Mixin(Level.class)
abstract class LevelMixin {
    @Inject(method = "guardEntityTick", at = @At("RETURN"), require = 0)
    private void bcp$betweenEntities(CallbackInfo ci) {
        this.bcp$safePoint();
    }

    @Inject(
            method = "tickBlockEntities",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V", shift = At.Shift.AFTER),
            require = 0)
    private void bcp$betweenBlockEntities(CallbackInfo ci) {
        this.bcp$safePoint();
    }

    @Unique
    private void bcp$safePoint() {
        if ((Object) this instanceof ServerLevel level) {
            PlayerLane.safePoint(level);
        }
    }
}
