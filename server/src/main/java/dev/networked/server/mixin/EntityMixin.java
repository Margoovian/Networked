package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.PortalExit;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PortalProcessor;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Players who are teleported or go through a portal do not make the server wait for chunks. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @Shadow
    public PortalProcessor portalProcess;

    /** NeoForge adds this wait for the chunk that an entity is moved to. Vanilla does without. */
    @WrapWithCondition(
            method = "setPosRaw",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getChunk(II)Lnet/minecraft/world/level/chunk/LevelChunk;"))
    private boolean networked$mustWaitForChunk(Level level, int chunkX, int chunkZ) {
        return !((Object) this instanceof ServerPlayer player) || !Arrival.canWait(player);
    }

    /** Vanilla asks again in every tick in which the player stands in the portal. */
    @ModifyExpressionValue(
            method = "handlePortal",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/PortalProcessor;processPortalTeleportation(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Z)Z"))
    private boolean networked$prepareExit(boolean isTimeToGo) {
        return isTimeToGo && (!((Object) this instanceof ServerPlayer player) || PortalExit.prepare(player, this.portalProcess));
    }
}
