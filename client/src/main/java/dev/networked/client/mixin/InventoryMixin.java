package dev.networked.client.mixin;

import dev.networked.client.claims.PickupPredictions;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Inventory.class)
abstract class InventoryMixin {
    @Inject(method = "setItem", at = @At("HEAD"))
    private void networked$slotReplaced(int slot, ItemStack stack, CallbackInfo ci) {
        PickupPredictions.onSlotReplaced((Inventory) (Object) this, slot);
    }
}
