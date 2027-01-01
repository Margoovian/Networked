package dev.networked.client;

import dev.networked.client.claims.PickupPredictions;
import dev.networked.client.mining.MiningPredictions;
import dev.networked.client.motion.SmoothMotion;
import dev.networked.common.ClientHooks;
import dev.networked.common.NetworkedCommon;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.common.protocol.VerdictPayload;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.loading.FMLEnvironment;

/** Entry point of the client mod: registers its config and passes ticks and server messages on. */
@Mod(NetworkedClient.MOD_ID)
public final class NetworkedClient implements ClientHooks {
    public static final String MOD_ID = "networked_client";

    public NetworkedClient() {
        if (FMLEnvironment.dist.isDedicatedServer()) {
            return;
        }

        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        NetworkedCommon.setClientHooks(this);

        MinecraftForge.EVENT_BUS.addListener(FieldOfView::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(MiningPredictions::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(PickupPredictions::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(SmoothMotion::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(SmoothMotion::onLoggingOut);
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
