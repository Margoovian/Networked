package dev.networked.server.clock;

import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Owns the {@link ServerClock} of the running server. Server thread only. */
public final class ServerClocks {
    /** Vanilla's 20 ticks a second. Used until a server starts and says otherwise. */
    private static final long DEFAULT_NANOS_PER_TICK = 50_000_000L;

    private static ServerClock clock = new ServerClock(System.nanoTime(), DEFAULT_NANOS_PER_TICK);

    private ServerClocks() {}

    public static int ticksAt(long nanos) {
        return clock.ticksAt(nanos);
    }

    @SubscribeEvent
    static void onServerStarting(ServerAboutToStartEvent event) {
        clock = new ServerClock(System.nanoTime(), nanosPerTick(event.getServer()));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onServerTick(ServerTickEvent.Pre event) {
        clock.advance(System.nanoTime(), nanosPerTick(event.getServer()));
    }

    private static long nanosPerTick(MinecraftServer server) {
        return server.tickRateManager().nanosecondsPerTick();
    }
}
