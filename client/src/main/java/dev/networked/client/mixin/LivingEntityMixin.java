package dev.networked.client.mixin;

import dev.networked.client.motion.SmoothMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hands the places that the server sends to {@link SmoothMotion}. Entities with their own way of moving, such as shulkers, do
 * not come through here and stay as they are.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin extends Entity {
    private LivingEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Inject(method = "lerpTo", at = @At("HEAD"), cancellable = true)
    private void networked$moveSmoothly(double x, double y, double z, float yaw, float pitch, int steps, boolean teleport, CallbackInfo callback) {
        if (SmoothMotion.onUpdate(this.networked$self(), new Vec3(x, y, z), yaw, pitch, steps)) {
            callback.cancel();
        }
    }

    @ModifyVariable(method = "lerpHeadTo", at = @At("HEAD"), argsOnly = true)
    private int networked$turnHeadSmoothly(int steps) {
        return SmoothMotion.headSteps(this.networked$self(), steps);
    }

    @Unique
    private LivingEntity networked$self() {
        return (LivingEntity) (Object) this;
    }
}
