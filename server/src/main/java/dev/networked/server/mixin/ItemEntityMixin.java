package dev.networked.server.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.server.claims.ItemClaims;
import dev.networked.server.claims.PickupClock;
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
    /** Vanilla's pickup delay for items that can never be picked up. */
    @Unique
    private static final int NETWORKED$NEVER = 32767;

    @Unique
    private static final long NETWORKED$NANOS_PER_TICK = 50_000_000L;

    @Shadow
    private int pickupDelay;

    @Unique
    private long networked$pickableAt = System.nanoTime();

    /** Vanilla only counts down. A higher delay than last time means another mod wrote the field directly. */
    @Unique
    private int networked$lastDelay;

    @Override
    public boolean networked$neverPickable() {
        return this.pickupDelay == NETWORKED$NEVER || this.pickupDelay < 0;
    }

    @Override
    public long networked$pickableAtNanos() {
        if (this.pickupDelay > this.networked$lastDelay) {
            this.networked$pickableAt = System.nanoTime() + this.pickupDelay * NETWORKED$NANOS_PER_TICK;
        }

        this.networked$lastDelay = this.pickupDelay;
        return this.networked$pickableAt;
    }

    @Inject(
            method = {"setDefaultPickUpDelay", "setNoPickUpDelay", "setNeverPickUp", "setPickUpDelay", "readAdditionalSaveData"},
            at = @At("TAIL"))
    private void networked$startClock(CallbackInfo callback) {
        this.networked$lastDelay = this.pickupDelay;
        this.networked$pickableAt = System.nanoTime() + this.pickupDelay * NETWORKED$NANOS_PER_TICK;
    }

    /** Vanilla keeps the longer delay of the two. */
    @Inject(
            method = "merge(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"))
    private static void networked$mergeClocks(ItemEntity into, ItemStack intoStack, ItemEntity from, ItemStack fromStack, CallbackInfo callback) {
        ItemEntityMixin target = (ItemEntityMixin) (Object) into;
        ItemEntityMixin source = (ItemEntityMixin) (Object) from;

        long sourcePickableAt = source.networked$pickableAtNanos();
        long targetPickableAt = target.networked$pickableAtNanos();

        // Nano times may overflow, so only their difference tells which one is later.
        if (sourcePickableAt - targetPickableAt > 0) {
            target.networked$pickableAt = sourcePickableAt;
        }

        target.networked$lastDelay = Math.max(target.pickupDelay, source.pickupDelay);
    }

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void networked$keepForHolder(Player player, CallbackInfo callback) {
        if (ItemClaims.isReservedForOther((ItemEntity) (Object) this, player.getUUID())) {
            callback.cancel();
        }
    }

    @ModifyExpressionValue(
            method = "playerTouch",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/item/ItemEntity;pickupDelay:I"))
    private int networked$ignoreTickDelay(int delay) {
        return ItemClaims.ignoresTickDelay((ItemEntity) (Object) this) ? 0 : delay;
    }

    /** Both items in a merge are checked with this. */
    @ModifyReturnValue(method = "isMergable", at = @At("RETURN"))
    private boolean networked$doNotMergeClaimed(boolean mergable) {
        return mergable && !ItemClaims.isReserved((ItemEntity) (Object) this);
    }

    /** Every vanilla mob that takes items asks this first: villagers, piglins, foxes, allays and the rest. */
    @ModifyReturnValue(method = "hasPickUpDelay", at = @At("RETURN"))
    private boolean networked$hideClaimedFromMobs(boolean delayed) {
        return delayed || ItemClaims.isReserved((ItemEntity) (Object) this);
    }
}
