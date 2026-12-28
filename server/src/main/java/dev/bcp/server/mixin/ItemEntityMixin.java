package dev.bcp.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.bcp.server.claims.ItemClaims;
import dev.bcp.server.claims.PickupClock;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times the pickup delay by the clock, and keeps claimed items away from everyone but their holder. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements PickupClock {
    @Unique
    private static final int BCP$NEVER = 32767;
    @Unique
    private static final long BCP$NANOS_PER_TICK = 50_000_000L;

    @Shadow
    private int pickupDelay;

    @Unique
    private long bcp$pickableAt = System.nanoTime();
    /** Vanilla only counts down. A higher delay than last time means another mod wrote the field directly. */
    @Unique
    private int bcp$lastDelay;

    @Override
    public boolean bcp$neverPickable() {
        return this.pickupDelay == BCP$NEVER || this.pickupDelay < 0;
    }

    @Override
    public long bcp$pickableAtNanos() {
        if (this.pickupDelay > this.bcp$lastDelay) {
            this.bcp$pickableAt = System.nanoTime() + this.pickupDelay * BCP$NANOS_PER_TICK;
        }
        this.bcp$lastDelay = this.pickupDelay;
        return this.bcp$pickableAt;
    }

    @Inject(
            method = {"setDefaultPickUpDelay", "setNoPickUpDelay", "setNeverPickUp", "setPickUpDelay", "readAdditionalSaveData"},
            at = @At("TAIL"))
    private void bcp$startClock(CallbackInfo ci) {
        this.bcp$lastDelay = this.pickupDelay;
        this.bcp$pickableAt = System.nanoTime() + this.pickupDelay * BCP$NANOS_PER_TICK;
    }

    /** Vanilla keeps the longer delay of the two. */
    @Inject(
            method = "merge(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"))
    private static void bcp$mergeClocks(ItemEntity into, ItemStack intoStack, ItemEntity from, ItemStack fromStack, CallbackInfo ci) {
        ItemEntityMixin target = (ItemEntityMixin) (Object) into;
        long other = ((PickupClock) from).bcp$pickableAtNanos();
        if (other - target.bcp$pickableAtNanos() > 0) {
            target.bcp$pickableAt = other;
        }
        target.bcp$lastDelay = Math.max(target.pickupDelay, ((ItemEntityMixin) (Object) from).pickupDelay);
    }

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void bcp$keepForHolder(Player player, CallbackInfo ci) {
        if (ItemClaims.isReservedForOther((ItemEntity) (Object) this, player.getUUID())) {
            ci.cancel();
        }
    }

    @ModifyExpressionValue(
            method = "playerTouch",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/item/ItemEntity;pickupDelay:I"))
    private int bcp$ignoreTickDelay(int delay) {
        return ItemClaims.ignoresTickDelay((ItemEntity) (Object) this) ? 0 : delay;
    }

    /** Both items in a merge are checked with this. */
    @ModifyReturnValue(method = "isMergable", at = @At("RETURN"))
    private boolean bcp$doNotMergeClaimed(boolean mergable) {
        return mergable && !ItemClaims.isReserved((ItemEntity) (Object) this);
    }

    /** Every vanilla mob that takes items asks this first: villagers, piglins, foxes, allays and the rest. */
    @ModifyReturnValue(method = "hasPickUpDelay", at = @At("RETURN"))
    private boolean bcp$hideClaimedFromMobs(boolean delayed) {
        return delayed || ItemClaims.isReserved((ItemEntity) (Object) this);
    }
}
