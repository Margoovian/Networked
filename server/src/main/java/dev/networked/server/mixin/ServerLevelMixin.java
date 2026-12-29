package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.networked.server.dev.LagSimulator;
import dev.networked.server.lane.Arrival;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Skips the ticks of players who wait for the chunks around them. Forge has no event for this. */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @WrapWithCondition(method = "tickNonPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private boolean networked$mayTick(Entity entity) {
        LagSimulator.beforeEntity(entity);
        return Arrival.mayTick(entity);
    }
}
