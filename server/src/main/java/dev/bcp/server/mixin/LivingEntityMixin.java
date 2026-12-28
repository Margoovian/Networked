package dev.bcp.server.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.bcp.server.clock.ServerClocks;
import dev.bcp.server.lane.PlayerTime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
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
    @Unique
    private int bcp$protectedUntil;
    @Unique
    private boolean bcp$protected;

    private LivingEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    /** A player's protection and shield cooldown count in the player's own time, whoever attacks. */
    @WrapMethod(method = "hurt")
    private boolean bcp$hurtInPlayerTime(DamageSource source, float amount, Operation<Boolean> hurt) {
        if (!((Object) this instanceof ServerPlayer)) {
            return hurt.call(source, amount);
        }
        boolean[] result = new boolean[1];
        PlayerTime.run(() -> result[0] = hurt.call(source, amount));
        return result[0];
    }

    @Inject(method = "hurt", at = @At("HEAD"))
    private void bcp$shortenProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (this.bcp$protected && source.getEntity() instanceof ServerPlayer && PlayerTime.isOn()) {
            int left = this.bcp$protectedUntil - ServerClocks.ticksAt(System.nanoTime());
            this.invulnerableTime = Math.min(this.invulnerableTime, Math.max(left, 0));
        }
    }

    @Inject(
            method = "hurt",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/LivingEntity;invulnerableTime:I", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void bcp$startProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        this.bcp$protected = true;
        this.bcp$protectedUntil = ServerClocks.ticksAt(System.nanoTime()) + this.invulnerableTime;
    }
}
