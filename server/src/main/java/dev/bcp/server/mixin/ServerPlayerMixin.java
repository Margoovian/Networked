package dev.bcp.server.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.bcp.server.lane.PlayerTime;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    @WrapMethod(method = "tick")
    private void bcp$tickInPlayerTime(Operation<Void> tick) {
        PlayerTime.run(tick::call);
    }

    @WrapMethod(method = "doTick")
    private void bcp$doTickInPlayerTime(Operation<Void> tick) {
        PlayerTime.run(tick::call);
    }
}
