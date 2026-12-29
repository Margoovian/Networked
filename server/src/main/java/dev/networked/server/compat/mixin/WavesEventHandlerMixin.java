package dev.networked.server.compat.mixin;

import dev.networked.server.lane.PlayerTicks;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps Waves out of extra player ticks.
 *
 * <p>Waves looks for a shore near each player at certain world times, and the server waits for the result. World time does
 * not pass during extra player ticks, so there it would only repeat that search, which can take longer than a whole tick.
 */
@Pseudo
@Mixin(targets = "waves.EventHandler", remap = false)
abstract class WavesEventHandlerMixin {
    @Inject(method = "handleWaves", at = @At("HEAD"), cancellable = true, require = 0)
    private static void networked$onlyWithTheWorld(PlayerTickEvent.Post event, CallbackInfo callback) {
        if (PlayerTicks.isExtra()) {
            callback.cancel();
        }
    }
}
