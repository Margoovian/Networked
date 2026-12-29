package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.networked.server.dev.LagSimulator;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.PortalExit;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Players who are teleported or go through a portal do not make the server wait for chunks. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @Shadow
    protected int portalTime;

    @Shadow
    public abstract int getPortalWaitTime();

    /** Forge adds this wait for the chunk that an entity is moved to. Vanilla does without. */
    @WrapWithCondition(
            method = "setPosRaw",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getChunk(II)Lnet/minecraft/world/level/chunk/LevelChunk;"))
    private boolean networked$mustWaitForChunk(Level level, int chunkX, int chunkZ) {
        return !((Object) this instanceof ServerPlayer player) || !Arrival.canWait(player);
    }

    /** Vanilla asks this in every tick in which the entity stands in the portal. Whoever has to wait cannot go yet. */
    @ModifyExpressionValue(method = "handleNetherPortal", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isPassenger()Z"))
    private boolean networked$prepareExit(boolean cannotGo) {
        boolean isTimeToGo = !cannotGo && this.portalTime >= this.getPortalWaitTime();

        if (isTimeToGo && (Object) this instanceof ServerPlayer player) {
            return !PortalExit.prepareNetherPortal(player);
        }

        return cannotGo;
    }

    /** Entities that ride another one tick here, and all others in {@link ServerLevelMixin}. */
    @WrapWithCondition(method = "rideTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private boolean networked$mayTick(Entity entity) {
        LagSimulator.beforeEntity(entity);
        return Arrival.mayTick(entity);
    }
}
