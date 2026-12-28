package dev.bcp.server;

import dev.bcp.common.BcpCommon;
import dev.bcp.server.claims.ItemClaims;
import dev.bcp.server.clock.ServerClocks;
import dev.bcp.server.compat.Tt20;
import dev.bcp.server.dev.BcpCommand;
import dev.bcp.server.dev.LagSimulator;
import dev.bcp.server.lane.PlayerLane;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

/** Also loads in the client's game if installed there, where it serves singleplayer and LAN worlds. */
@Mod(BcpServer.MOD_ID)
public final class BcpServer {
    public static final String MOD_ID = "bcp_server";

    public BcpServer(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, ServerConfig.SPEC);
        BcpCommon.setServerHooks(ItemClaims::onClaimItem);
        NeoForge.EVENT_BUS.register(ServerClocks.class);
        NeoForge.EVENT_BUS.register(ItemClaims.class);
        NeoForge.EVENT_BUS.register(PlayerLane.class);
        NeoForge.EVENT_BUS.register(Tt20.class);
        NeoForge.EVENT_BUS.register(LagSimulator.class);
        NeoForge.EVENT_BUS.addListener(BcpCommand::register);
    }
}
