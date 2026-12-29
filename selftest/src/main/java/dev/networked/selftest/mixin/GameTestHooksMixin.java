package dev.networked.selftest.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.neoforged.neoforge.gametest.GameTestHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** NeoForge only offers game tests in a development environment, where some big mods refuse to load. */
@Mixin(GameTestHooks.class)
abstract class GameTestHooksMixin {
    @ModifyReturnValue(method = "isGametestEnabled", at = @At("RETURN"))
    private static boolean networked$alsoInPacks(boolean isDevelopment) {
        return isDevelopment || System.getProperty("networked.selftest", "").equals("dedicated");
    }
}
