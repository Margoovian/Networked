package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.networked.client.claims.PickupPredictions;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Stops drawing dropped items that are shown as picked up. */
@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    /** The pickup animation does not ask this method, so it still draws. */
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean networked$hidePickedUp(boolean shouldRender, @Local(argsOnly = true) Entity entity) {
        return shouldRender && !PickupPredictions.isHidden(entity);
    }
}
