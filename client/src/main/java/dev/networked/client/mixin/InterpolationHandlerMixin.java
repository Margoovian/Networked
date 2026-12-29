package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.client.motion.SmoothMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hands the places that the server sends to {@link SmoothMotion}.
 *
 * <p>Here and not where the packets arrive, because mods may replace that part. Entities with their own way of moving, such as
 * shulkers, do not come through here and stay as they are.
 */
@Mixin(InterpolationHandler.class)
abstract class InterpolationHandlerMixin {
    @Shadow
    @Final
    private Entity entity;

    @Shadow
    private int interpolationSteps;

    @Inject(method = "interpolateTo", at = @At("HEAD"), cancellable = true)
    private void networked$moveSmoothly(Vec3 position, float yaw, float pitch, CallbackInfo callback) {
        if (this.entity instanceof LivingEntity living && SmoothMotion.onUpdate(living, position, yaw, pitch, this.interpolationSteps)) {
            callback.cancel();
        }
    }

    // Vanilla asks for these when an update leaves something out, or is relative to them.

    @ModifyReturnValue(method = "position", at = @At("RETURN"))
    private Vec3 networked$latestPosition(Vec3 vanilla) {
        return this.entity instanceof LivingEntity living ? SmoothMotion.latestPosition(living, vanilla) : vanilla;
    }

    @ModifyReturnValue(method = "yRot", at = @At("RETURN"))
    private float networked$latestYaw(float vanilla) {
        return this.entity instanceof LivingEntity living ? SmoothMotion.latestYaw(living, vanilla) : vanilla;
    }

    @ModifyReturnValue(method = "xRot", at = @At("RETURN"))
    private float networked$latestPitch(float vanilla) {
        return this.entity instanceof LivingEntity living ? SmoothMotion.latestPitch(living, vanilla) : vanilla;
    }
}
