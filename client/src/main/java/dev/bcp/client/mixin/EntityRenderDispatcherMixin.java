package dev.bcp.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.bcp.client.claims.PickupPredictions;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    /** The pickup animation does not ask this method, so it still draws. */
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean bcp$hidePickedUp(boolean shouldRender, @Local(argsOnly = true) Entity entity) {
        return shouldRender && !PickupPredictions.isHidden(entity);
    }
}
