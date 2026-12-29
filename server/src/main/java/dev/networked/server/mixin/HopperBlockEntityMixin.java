package dev.networked.server.mixin;

import dev.networked.server.claims.ItemClaims;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps hoppers away from dropped items that a player has claimed. */
@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin {
    /** Every hopper and hopper minecart takes dropped items through here. */
    @Inject(
            method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z",
            at = @At("HEAD"),
            cancellable = true)
    private static void networked$leaveClaimedItems(Container container, ItemEntity item, CallbackInfoReturnable<Boolean> callback) {
        if (ItemClaims.isReserved(item)) {
            callback.setReturnValue(false);
        }
    }
}
