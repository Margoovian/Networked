package dev.networked.server.mixin;

import dev.networked.server.lane.PlayerTicks;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notices when a singleplayer game is paused. Dedicated servers do not have this class. */
@Mixin(IntegratedServer.class)
abstract class IntegratedServerMixin {
    /** Runs in place of every tick that a paused game leaves out. */
    @Inject(method = "tickPaused", at = @At("HEAD"))
    private void networked$noticePause(CallbackInfo callback) {
        PlayerTicks.onPaused((IntegratedServer) (Object) this);
    }
}
