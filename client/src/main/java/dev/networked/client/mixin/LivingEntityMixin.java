package dev.networked.client.mixin;

import dev.networked.client.motion.SmoothMotion;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Lets heads turn at the pace of the server. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @ModifyVariable(method = "lerpHeadTo", at = @At("HEAD"), argsOnly = true)
    private int networked$turnHeadSmoothly(int steps) {
        return SmoothMotion.headSteps((LivingEntity) (Object) this, steps);
    }
}
