package dev.networked.server;

import dev.networked.common.NetworkedCommon;
import dev.networked.common.ServerHooks;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.server.claims.ItemClaims;
import dev.networked.server.clock.ServerClocks;
import dev.networked.server.clock.TickBroadcast;
import dev.networked.server.compat.Tt20;
import dev.networked.server.dev.LagSimulator;
import dev.networked.server.dev.NetworkedCommand;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.ChunksAhead;
import dev.networked.server.lane.PlayerLane;
import dev.networked.server.motion.MobPaths;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

/** Entry point of the server jar. Also loads in the client's game if installed there, where it serves singleplayer and LAN worlds. */
@Mod(NetworkedServer.MOD_ID)
public final class NetworkedServer implements ServerHooks {
    public static final String MOD_ID = "networked_server";

    public NetworkedServer() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ServerConfig.SPEC);

        NetworkedCommon.setServerHooks(this);

        MinecraftForge.EVENT_BUS.register(ServerClocks.class);
        MinecraftForge.EVENT_BUS.register(TickBroadcast.class);
        MinecraftForge.EVENT_BUS.register(MobPaths.class);
        MinecraftForge.EVENT_BUS.register(ItemClaims.class);
        MinecraftForge.EVENT_BUS.register(PlayerLane.class);
        MinecraftForge.EVENT_BUS.register(Arrival.class);
        MinecraftForge.EVENT_BUS.register(Tt20.class);
        MinecraftForge.EVENT_BUS.register(LagSimulator.class);

        MinecraftForge.EVENT_BUS.addListener(NetworkedCommand::register);
    }

    @Override
    public void onClaimItem(ServerPlayer player, ClaimItemPayload claim) {
        ItemClaims.onClaimItem(player, claim);
    }

    @Override
    public void onFieldOfView(ServerPlayer player, FieldOfViewPayload fieldOfView) {
        ChunksAhead.onFieldOfView(player, fieldOfView);
    }
}
