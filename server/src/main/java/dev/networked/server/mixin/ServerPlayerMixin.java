package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.networked.server.lane.PlayerTime;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

/** Marks everything that happens in a player's ticks as the player's own time. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    @WrapMethod(method = "tick")
    private void networked$tickInPlayerTime(Operation<Void> tick) {
        PlayerTime.run(tick::call);
    }

    @WrapMethod(method = "doTick")
    private void networked$doTickInPlayerTime(Operation<Void> tick) {
        PlayerTime.run(tick::call);
    }
}
