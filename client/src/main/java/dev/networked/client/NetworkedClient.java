package dev.networked.client;

import dev.networked.client.claims.PickupPredictions;
import dev.networked.client.mining.MiningPredictions;
import dev.networked.common.NetworkedCommon;
import dev.networked.common.ClientHooks;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.VerdictPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

/** Entry point of the client mod: registers its config and passes ticks and server messages to the predictions. */
@Mod(value = NetworkedClient.MOD_ID, dist = Dist.CLIENT)
public final class NetworkedClient implements ClientHooks {
    public static final String MOD_ID = "networked_client";

    public NetworkedClient(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        NetworkedCommon.setClientHooks(this);

        NeoForge.EVENT_BUS.addListener(MiningPredictions::onClientTick);
        NeoForge.EVENT_BUS.addListener(PickupPredictions::onClientTick);
    }

    @Override
    public void onVerdict(VerdictPayload payload) {
        MiningPredictions.onVerdict(payload);
    }

    @Override
    public void onClaimResult(ClaimResultPayload payload) {
        PickupPredictions.onClaimResult(payload);
    }
}
