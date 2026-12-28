package dev.bcp.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.bcp.client.mining.PredictionState;
import dev.bcp.client.mining.ActionLedger;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockStatePredictionHandler.class)
abstract class BlockStatePredictionHandlerMixin implements PredictionState {
    @Unique
    private final ActionLedger bcp$ledger = new ActionLedger();
    @Unique
    private int bcp$lastAcked = -1;

    @Override
    public ActionLedger bcp$ledger() {
        return this.bcp$ledger;
    }

    @Override
    public int bcp$lastAcked() {
        return this.bcp$lastAcked;
    }

    @Inject(method = "endPredictionsUpTo", at = @At("HEAD"))
    private void bcp$rememberAck(int sequence, ClientLevel level, CallbackInfo ci) {
        this.bcp$lastAcked = Math.max(this.bcp$lastAcked, sequence);
    }

    /** Makes a held action look newer than any acknowledgement, so vanilla leaves it alone. */
    @ModifyExpressionValue(
            method = "endPredictionsUpTo",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/prediction/BlockStatePredictionHandler$ServerVerifiedState;sequence:I"))
    private int bcp$keepPending(int sequence) {
        return this.bcp$ledger.isPending(sequence) ? Integer.MAX_VALUE : sequence;
    }
}
