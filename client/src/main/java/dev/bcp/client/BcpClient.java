package dev.bcp.client;

import dev.bcp.client.claims.PickupPredictions;
import dev.bcp.client.mining.MiningPredictions;
import dev.bcp.common.BcpCommon;
import dev.bcp.common.ClientHooks;
import dev.bcp.common.protocol.ClaimResultPayload;
import dev.bcp.common.protocol.VerdictPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = BcpClient.MOD_ID, dist = Dist.CLIENT)
public final class BcpClient implements ClientHooks {
    public static final String MOD_ID = "bcp_client";

    public BcpClient(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        BcpCommon.setClientHooks(this);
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
