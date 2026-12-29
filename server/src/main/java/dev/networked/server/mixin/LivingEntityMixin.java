package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.networked.server.clock.ServerClocks;
import dev.networked.server.lane.PlayerTime;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * After a hit, a mob cannot be hurt for half a second. On a slow server its ticks make that much longer, and a player's
 * next hits do nothing. For players, that half second is timed by the clock.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin extends Entity {
    @Shadow
    public int damageCooldownTime;

    @Unique
    private int networked$protectedUntil;

    @Unique
    private boolean networked$protected;

    private LivingEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    /** A player's protection and shield cooldown count in the player's own time, whoever attacks. */
    @WrapMethod(method = "hurtServer")
    private boolean networked$hurtInPlayerTime(ServerLevel level, DamageSource source, float amount, Operation<Boolean> hurt) {
        if (!((Object) this instanceof ServerPlayer)) {
            return hurt.call(level, source, amount);
        }

        boolean[] result = new boolean[1];
        PlayerTime.run(() -> result[0] = hurt.call(level, source, amount));
        return result[0];
    }

    @Inject(method = "hurtServer", at = @At("HEAD"))
    private void networked$shortenProtection(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> callback) {
        if (this.networked$protected && source.getEntity() instanceof ServerPlayer && PlayerTime.isOn()) {
            int now = ServerClocks.ticksAt(System.nanoTime());
            int ticksLeft = Math.max(this.networked$protectedUntil - now, 0);
            this.damageCooldownTime = Math.min(this.damageCooldownTime, ticksLeft);
        }
    }

    @Inject(
            method = "hurtServer",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/LivingEntity;damageCooldownTime:I", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void networked$startProtection(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> callback) {
        int now = ServerClocks.ticksAt(System.nanoTime());
        this.networked$protected = true;
        this.networked$protectedUntil = now + this.damageCooldownTime;
    }
}
