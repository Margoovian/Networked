package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.client.motion.SmoothMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets vanilla ask for the latest place of an entity, and not for the one on screen, as long as they differ. */
@Mixin(Entity.class)
abstract class EntityMixin {
    @ModifyReturnValue(method = "isInterpolating", at = @At("RETURN"))
    private boolean networked$isOnTheWay(boolean vanilla) {
        return vanilla || (Object) this instanceof LivingEntity living && SmoothMotion.isOnTheWay(living);
    }
}
