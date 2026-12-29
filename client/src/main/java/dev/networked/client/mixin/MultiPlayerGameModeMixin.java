package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.networked.client.claims.PickupPredictions;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the pickup predictions see which slots a menu click changes, and reports when the player drops the selected item. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
    @WrapOperation(
            method = "handleContainerInput",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;clicked(IILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V"))
    private void networked$click(AbstractContainerMenu menu, int slot, int button, ContainerInput input, Player player, Operation<Void> original) {
        PickupPredictions.aroundClick(() -> original.call(menu, slot, button, input, player));
    }

    @Inject(method = "dropItem", at = @At("RETURN"))
    private void networked$dropped(LocalPlayer player, boolean fullStack, CallbackInfo callback) {
        PickupPredictions.onDrop();
    }
}
