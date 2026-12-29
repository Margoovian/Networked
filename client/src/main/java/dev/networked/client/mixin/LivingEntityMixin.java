package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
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
 * Hands the places that the server sends to {@link SmoothMotion}.
 *
 * <p>Here and not where the packets arrive, because Sable replaces that part. Entities with their own way of moving, such as
 * shulkers, do not come through here and stay as they are.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin extends Entity {
    private LivingEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Inject(method = "lerpTo", at = @At("HEAD"), cancellable = true)
    private void networked$moveSmoothly(double x, double y, double z, float yaw, float pitch, int steps, CallbackInfo callback) {
        if (SmoothMotion.onUpdate(this.networked$self(), new Vec3(x, y, z), yaw, pitch, steps)) {
            callback.cancel();
        }
    }

    @ModifyVariable(method = "lerpHeadTo", at = @At("HEAD"), argsOnly = true)
    private int networked$turnHeadSmoothly(int steps) {
        return SmoothMotion.headSteps(this.networked$self(), steps);
    }

    // Vanilla asks for these when an update leaves something out, and then sends them back as the new target.

    @ModifyReturnValue(method = "lerpTargetX", at = @At("RETURN"))
    private double networked$latestX(double vanilla) {
        return SmoothMotion.latestPosition(this.networked$self(), new Vec3(vanilla, 0, 0)).x;
    }

    @ModifyReturnValue(method = "lerpTargetY", at = @At("RETURN"))
    private double networked$latestY(double vanilla) {
        return SmoothMotion.latestPosition(this.networked$self(), new Vec3(0, vanilla, 0)).y;
    }

    @ModifyReturnValue(method = "lerpTargetZ", at = @At("RETURN"))
    private double networked$latestZ(double vanilla) {
        return SmoothMotion.latestPosition(this.networked$self(), new Vec3(0, 0, vanilla)).z;
    }

    @ModifyReturnValue(method = "lerpTargetYRot", at = @At("RETURN"))
    private float networked$latestYaw(float vanilla) {
        return SmoothMotion.latestYaw(this.networked$self(), vanilla);
    }

    @ModifyReturnValue(method = "lerpTargetXRot", at = @At("RETURN"))
    private float networked$latestPitch(float vanilla) {
        return SmoothMotion.latestPitch(this.networked$self(), vanilla);
    }

    @Unique
    private LivingEntity networked$self() {
        return (LivingEntity) (Object) this;
    }
}
