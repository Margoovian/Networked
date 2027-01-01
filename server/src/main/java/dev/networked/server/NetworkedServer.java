package dev.networked.server;

import dev.networked.common.NetworkedCommon;
import dev.networked.common.ServerHooks;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.server.claims.ItemClaims;
import dev.networked.server.clock.ServerClocks;
import dev.networked.server.clock.TickBroadcast;
import dev.networked.server.compat.Tt20;
import dev.networked.server.dev.NetworkedCommand;
import dev.networked.server.dev.LagSimulator;
import dev.networked.server.lane.Arrival;
import dev.networked.server.lane.ChunksAhead;
import dev.networked.server.lane.PlayerLane;
import dev.networked.server.motion.MobPaths;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

/** Entry point of the server jar. Also loads in the client's game if installed there, where it serves singleplayer and LAN worlds. */
@Mod(NetworkedServer.MOD_ID)
public final class NetworkedServer implements ServerHooks {
    public static final String MOD_ID = "networked_server";

    public NetworkedServer(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, ServerConfig.SPEC);

        NetworkedCommon.setServerHooks(this);

        NeoForge.EVENT_BUS.register(ServerClocks.class);
        NeoForge.EVENT_BUS.register(TickBroadcast.class);
        NeoForge.EVENT_BUS.register(MobPaths.class);
        NeoForge.EVENT_BUS.register(ItemClaims.class);
        NeoForge.EVENT_BUS.register(PlayerLane.class);
        NeoForge.EVENT_BUS.register(Arrival.class);
        NeoForge.EVENT_BUS.register(Tt20.class);
        NeoForge.EVENT_BUS.register(LagSimulator.class);

        NeoForge.EVENT_BUS.addListener(NetworkedCommand::register);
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
