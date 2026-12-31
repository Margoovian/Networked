package dev.networked.client;

import dev.networked.client.claims.PickupPredictions;
import dev.networked.client.mining.MiningPredictions;
import dev.networked.client.motion.SmoothMotion;
import dev.networked.common.NetworkedCommon;
import dev.networked.common.ClientHooks;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** Entry point of the client mod: registers its config and passes ticks and server messages on. */
@Mod(value = NetworkedClient.MOD_ID, dist = Dist.CLIENT)
public final class NetworkedClient implements ClientHooks {
    public static final String MOD_ID = "networked_client";

    public NetworkedClient(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        NetworkedCommon.setClientHooks(this);

        NeoForge.EVENT_BUS.addListener(FieldOfView::onClientTick);
        NeoForge.EVENT_BUS.addListener(MiningPredictions::onClientTick);
        NeoForge.EVENT_BUS.addListener(PickupPredictions::onClientTick);
        NeoForge.EVENT_BUS.addListener(SmoothMotion::onClientTick);
        NeoForge.EVENT_BUS.addListener(SmoothMotion::onLoggingOut);
    }

    @Override
    public void onVerdict(VerdictPayload payload) {
        MiningPredictions.onVerdict(payload);
    }

    @Override
    public void onClaimResult(ClaimResultPayload payload) {
        PickupPredictions.onClaimResult(payload);
    }

    @Override
    public void onServerTick(ServerTickPayload payload) {
        SmoothMotion.onServerTick(payload);
    }
}
