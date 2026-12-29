package dev.networked.server.clock;

import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Owns the {@link ServerClock} of the running server. Server thread only. */
public final class ServerClocks {
    /** Vanilla's 20 ticks a second. */
    public static final long NANOS_PER_TICK = 50_000_000L;

    private static ServerClock clock = new ServerClock(System.nanoTime(), NANOS_PER_TICK);

    private ServerClocks() {}

    public static int ticksAt(long nanos) {
        return clock.ticksAt(nanos);
    }

    @SubscribeEvent
    public static void onServerStarting(ServerAboutToStartEvent event) {
        clock = new ServerClock(System.nanoTime(), NANOS_PER_TICK);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        clock.advance(System.nanoTime(), NANOS_PER_TICK);
    }
}
