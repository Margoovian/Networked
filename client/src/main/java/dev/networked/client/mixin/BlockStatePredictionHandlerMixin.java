package dev.networked.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.networked.client.mining.PredictionState;
import dev.networked.client.mining.ActionLedger;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers the last acknowledgement, and keeps predictions visible while the server has not decided on them. */
@Mixin(BlockStatePredictionHandler.class)
abstract class BlockStatePredictionHandlerMixin implements PredictionState {
    @Unique
    private final ActionLedger networked$ledger = new ActionLedger();

    @Unique
    private int networked$lastAcked = -1;

    @Override
    public ActionLedger networked$ledger() {
        return this.networked$ledger;
    }

    @Override
    public int networked$lastAcked() {
        return this.networked$lastAcked;
    }

    @Inject(method = "endPredictionsUpTo", at = @At("HEAD"))
    private void networked$rememberAck(int sequence, ClientLevel level, CallbackInfo callback) {
        this.networked$lastAcked = Math.max(this.networked$lastAcked, sequence);
    }

    /** Makes a held action look newer than any acknowledgement, so vanilla leaves it alone. */
    @ModifyExpressionValue(
            method = "endPredictionsUpTo",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/prediction/BlockStatePredictionHandler$ServerVerifiedState;sequence:I"))
    private int networked$keepPending(int sequence) {
        return this.networked$ledger.isPending(sequence) ? Integer.MAX_VALUE : sequence;
    }
}
