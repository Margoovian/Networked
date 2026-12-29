package dev.networked.server.clock;

import dev.networked.common.protocol.MobPath;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.server.motion.MobPaths;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Tells clients about every tick, so that they can show mobs and other players at the pace of the server. */
public final class TickBroadcast {
    private TickBroadcast() {}

    @SubscribeEvent
    static void afterTick(ServerTickEvent.Post event) {
        int tick = event.getServer().getTickCount();
        Map<ServerPlayer, List<MobPath>> mobPaths = MobPaths.takeUnsent();

        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            new ServerTickPayload(tick, mobPaths.getOrDefault(player, List.of())).sendTo(player);
        }
    }
}
