package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.networked.client.motion.SmoothMotion;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets heads turn at the pace of the server. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @ModifyExpressionValue(method = "lerpHeadTo", at = @At(value = "CONSTANT", args = "intValue=3"))
    private int networked$turnHeadSmoothly(int steps) {
        return SmoothMotion.headSteps((LivingEntity) (Object) this, steps);
    }
}
