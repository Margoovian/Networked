package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import dev.networked.client.claims.PickupPredictions;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the pickup predictions who took an item, and skips the sound and animation if they already played. */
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
}
