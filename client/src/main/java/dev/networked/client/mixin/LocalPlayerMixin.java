package dev.networked.client.mixin;

import dev.networked.client.claims.PickupPredictions;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Reports when the player drops the selected item. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    @Inject(method = "drop(Z)Z", at = @At("RETURN"))
    private void networked$dropped(boolean fullStack, CallbackInfoReturnable<Boolean> callback) {
        PickupPredictions.onDrop();
    }
}
