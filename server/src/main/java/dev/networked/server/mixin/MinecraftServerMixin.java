package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.server.lane.PlayerLane;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Hands everything that is queued for the server thread to the player lane, which picks out the work of players. */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @ModifyReturnValue(method = "wrapRunnable(Ljava/lang/Runnable;)Lnet/minecraft/server/TickTask;", at = @At("RETURN"))
    private TickTask networked$useLane(TickTask task, Runnable work) {
        return PlayerLane.wrap(task, work);
    }
}
