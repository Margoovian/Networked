package dev.networked.server.compat.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.networked.server.compat.Tt20;
import dev.networked.server.lane.PlayerTime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Tells TT20 that the TPS is fine during a player's time. Everything TT20 speeds up asks one of these two methods. */
@Pseudo
@Mixin(targets = "net.snackbag.tt20.util.TPSCalculator", remap = false)
abstract class Tt20CalculatorMixin {
    @ModifyReturnValue(method = "getMostAccurateTPS", at = @At("RETURN"), require = 0)
    private double networked$normalSpeedForPlayers(double tps) {
        Tt20.hookReached();
        return PlayerTime.isNow() ? 20.0 : tps;
    }

    @ModifyReturnValue(method = "applicableMissedTicks", at = @At("RETURN"), require = 0)
    private int networked$nothingMissedForPlayers(int missed) {
        Tt20.hookReached();
        return PlayerTime.isNow() ? 0 : missed;
    }
}
