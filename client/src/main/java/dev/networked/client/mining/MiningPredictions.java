package dev.networked.client.mining;

import dev.networked.common.protocol.Verdict;
import dev.networked.client.mixin.ClientLevelAccessor;
import dev.networked.common.protocol.VerdictPayload;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Applies the server's verdicts to the predictions the client is showing. */
public final class MiningPredictions {
    /** How long to trust a prediction without hearing back before showing the server's state again. */
    private static final long HOLD_MILLIS = 10_000L;

    private MiningPredictions() {}

    public static void onVerdict(VerdictPayload payload) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        PredictionState state = state(level);
        if (payload.verdict() == Verdict.PENDING) {
            state.networked$ledger().hold(payload.actionId(), Util.getMillis() + HOLD_MILLIS);
        } else if (state.networked$ledger().settle(payload.actionId())) {
            reconcile(level, state);
        }
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) {
            PredictionState state = state(level);
            if (state.networked$ledger().expire(Util.getMillis())) {
                reconcile(level, state);
            }
        }
    }

    /** Repeats the last acknowledgement, which now also covers the actions that were just released. */
    private static void reconcile(ClientLevel level, PredictionState state) {
        level.handleBlockChangedAck(state.networked$lastAcked());
    }

    private static PredictionState state(ClientLevel level) {
        return (PredictionState) ((ClientLevelAccessor) level).networked$predictionHandler();
    }
}
