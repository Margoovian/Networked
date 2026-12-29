package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.client.motion.SmoothMotion;
import net.minecraft.core.PositionAndRotation;
import net.minecraft.world.entity.AbstractInterpolationHandler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hands the places that the server sends to {@link SmoothMotion}.
 *
 * <p>Here and not where the packets arrive, because mods may replace that part. Entities with their own way of moving, such as
 * shulkers, do not come through here and stay as they are.
 */
@Mixin(AbstractInterpolationHandler.class)
abstract class AbstractInterpolationHandlerMixin {
    @Shadow
    @Final
    protected Entity entity;

    @Inject(method = "interpolateTo(Lnet/minecraft/world/entity/PositionPath;FFZ)Z", at = @At("HEAD"), cancellable = true)
    private void networked$moveSmoothly(@Nullable PositionPath way, float yaw, float pitch, boolean hasRotation, CallbackInfoReturnable<Boolean> callback) {
        if (this.entity instanceof LivingEntity living && SmoothMotion.onUpdate(living, way, yaw, pitch, hasRotation)) {
            callback.setReturnValue(true);
        }
    }

    /** For pistons and the like, which the client and the server both work out by themselves. */
    @Inject(method = "applyPredictedMovement", at = @At("HEAD"))
    private void networked$pushed(Vec3 way, CallbackInfo callback) {
        if (this.entity instanceof LivingEntity living) {
            SmoothMotion.onPushed(living, way);
        }
    }

    /** Vanilla asks for this when something is relative to the latest place. */
    @ModifyReturnValue(method = "target", at = @At("RETURN"))
    private PositionAndRotation networked$latestPlace(@Nullable PositionAndRotation vanilla) {
        return this.entity instanceof LivingEntity living ? SmoothMotion.latestOr(living, vanilla) : vanilla;
    }
}
