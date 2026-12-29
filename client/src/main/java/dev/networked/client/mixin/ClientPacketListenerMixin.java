package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import dev.networked.client.claims.PickupPredictions;
import dev.networked.client.motion.SmoothMotion;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the pickup predictions who took an item, and skips the sound and animation if they already played. Also fills in what
 * the server leaves out when an entity moves.
 */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @WrapWithCondition(
            method = "handleTakeItemEntity",
            // Only cosmetic, so not worth a crash if another mod changes the same call.
            require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private boolean networked$pickupSound(ClientLevel level, double x, double y, double z, SoundEvent sound, SoundSource source, float volume, float pitch, boolean delay, @Local(argsOnly = true) ClientboundTakeItemEntityPacket packet) {
        return !PickupPredictions.alreadyAnimated(packet);
    }

    @WrapWithCondition(
            method = "handleTakeItemEntity",
            // Only cosmetic, so not worth a crash if another mod changes the same call.
            require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/ParticleEngine;add(Lnet/minecraft/client/particle/Particle;)V"))
    private boolean networked$pickupAnimation(ParticleEngine engine, Particle particle, @Local(argsOnly = true) ClientboundTakeItemEntityPacket packet) {
        return !PickupPredictions.alreadyAnimated(packet);
    }

    @Inject(method = "handleTakeItemEntity", at = @At("RETURN"))
    private void networked$taken(ClientboundTakeItemEntityPacket packet, CallbackInfo callback) {
        PickupPredictions.onItemTaken(packet);
    }

    // An update may leave out the position or the rotation. Vanilla then uses the one that is shown right now, which is behind
    // what the server has sent.

    @ModifyExpressionValue(method = "handleMoveEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getX()D"))
    private double networked$latestX(double vanilla, @Local Entity entity) {
        return SmoothMotion.latestPosition(entity, new Vec3(vanilla, 0, 0)).x;
    }

    @ModifyExpressionValue(method = "handleMoveEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getY()D"))
    private double networked$latestY(double vanilla, @Local Entity entity) {
        return SmoothMotion.latestPosition(entity, new Vec3(0, vanilla, 0)).y;
    }

    @ModifyExpressionValue(method = "handleMoveEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getZ()D"))
    private double networked$latestZ(double vanilla, @Local Entity entity) {
        return SmoothMotion.latestPosition(entity, new Vec3(0, 0, vanilla)).z;
    }

    @ModifyExpressionValue(method = "handleMoveEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getYRot()F"))
    private float networked$latestYaw(float vanilla, @Local Entity entity) {
        return SmoothMotion.latestYaw(entity, vanilla);
    }

    @ModifyExpressionValue(method = "handleMoveEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getXRot()F"))
    private float networked$latestPitch(float vanilla, @Local Entity entity) {
        return SmoothMotion.latestPitch(entity, vanilla);
    }
}
