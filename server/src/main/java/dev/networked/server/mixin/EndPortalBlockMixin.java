package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.PlayerTicks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Players who go into the End do not make the server wait for its chunks. */
@Mixin(EndPortalBlock.class)
abstract class EndPortalBlockMixin {
    /** Vanilla asks again whenever the player moves in the portal. */
    @WrapOperation(
            method = "entityInside",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;changeDimension(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;"))
    private Entity networked$prepareExit(Entity entity, ServerLevel destination, Operation<Entity> changeDimension) {
        boolean isGoingToEnd = destination.dimension() == Level.END;

        if (isGoingToEnd && entity instanceof ServerPlayer player && Arrival.canWait(player) && !networked$canEnterEnd(player, destination)) {
            return null;
        }

        return changeDimension.call(entity, destination);
    }

    @Unique
    private static boolean networked$canEnterEnd(ServerPlayer player, ServerLevel end) {
        return ((PlayerTicks.Owner) player.connection).networked$arrival().canEnterEnd(player, end);
    }
}
