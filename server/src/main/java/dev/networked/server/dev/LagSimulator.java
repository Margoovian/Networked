package dev.networked.server.dev;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Fakes a slow server and a slow connection, for testing. Both are off unless set. */
public final class LagSimulator {
    private static final String HANDLER_NAME = "networked_delay";

    /** The last part of vanilla's pipeline, which handles the packets. */
    private static final String PACKET_HANDLER = "packet_handler";

    /** The longest that one entity takes while the server is busy. */
    private static final int SLICE_MILLIS = 5;

    private static volatile int tickLagMillis;

    /** Whether the lag is spread over the entities instead of coming in one piece. */
    private static volatile boolean spread;

    /** In {@link Util#getMillis} time. */
    private static long busyUntil;

    /** For players who join later. Everyone online has their own delay in their {@link DelayHandler}. */
    private static volatile int defaultPingMillis;

    private LagSimulator() {}

    /** Makes every server tick freeze for this long, in one piece. 200 ms gives 5 TPS. */
    public static void setTickLag(int millis) {
        setTickLag(millis, false);
    }

    /** With {@code spread}, every entity takes a few milliseconds, as on a server with too many mobs. */
    public static void setTickLag(int millis, boolean spread) {
        tickLagMillis = millis;
        LagSimulator.spread = spread;
    }

    /** Adds this much round-trip delay for everyone online and anyone who joins. */
    public static void setPing(MinecraftServer server, int millis) {
        defaultPingMillis = millis;
        server.getPlayerList().getPlayers().forEach(player -> setPing(player, millis));
    }

    /** Adds this much round-trip delay for one player, until they leave or the ping is set again. */
    public static void setPing(ServerPlayer player, int millis) {
        ChannelPipeline pipeline = player.connection.connection.channel().pipeline();
        DelayHandler handler = (DelayHandler) pipeline.get(HANDLER_NAME);

        if (handler == null) {
            handler = new DelayHandler();
            pipeline.addBefore(PACKET_HANDLER, HANDLER_NAME, handler);
        }

        handler.oneWayNanos = TimeUnit.MILLISECONDS.toNanos(millis) / 2;
    }

    /** Last, so that the lag falls inside the tick's work and not before the tick has begun. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerTick(TickEvent.ServerTickEvent event) throws InterruptedException {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        if (tickLagMillis > 0 && spread) {
            busyUntil = Util.getMillis() + tickLagMillis;
        } else if (tickLagMillis > 0) {
            Thread.sleep(tickLagMillis);
        }
    }

    /** Called right before an entity ticks. */
    public static void beforeEntity(Entity entity) {
        if (tickLagMillis <= 0 || !spread) {
            return;
        }

        boolean isOnServer = !entity.level().isClientSide;

        if (isOnServer && !(entity instanceof Player)) {
            beBusy(SLICE_MILLIS);
        }
    }

    /** With too few entities to fill the time, the rest comes in one piece. */
    @SubscribeEvent
    public static void afterServerTick(TickEvent.ServerTickEvent event) {
        boolean isOver = event.phase == TickEvent.Phase.END;

        if (isOver && tickLagMillis > 0 && spread) {
            beBusy(tickLagMillis);
        }
    }

    private static void beBusy(long mostMillis) {
        long millis = Math.min(mostMillis, busyUntil - Util.getMillis());

        if (millis <= 0) {
            return;
        }

        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (defaultPingMillis > 0 && event.getEntity() instanceof ServerPlayer player) {
            setPing(player, defaultPingMillis);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        tickLagMillis = 0;
        defaultPingMillis = 0;
    }

    /** Delays packets both ways without changing their order. Runs on the channel's own thread. */
    private static final class DelayHandler extends ChannelDuplexHandler {
        private final Queue<Runnable> reads = new ArrayDeque<>();
        private final Queue<Runnable> writes = new ArrayDeque<>();
        private volatile long oneWayNanos;

        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            this.delay(context, this.reads, () -> context.fireChannelRead(message));
        }

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            this.delay(context, this.writes, () -> context.writeAndFlush(message, promise));
        }

        /** Each timer releases the oldest packet, not its own, so the order holds even when the delay gets shorter. */
        private void delay(ChannelHandlerContext context, Queue<Runnable> waiting, Runnable packet) {
            long nanos = this.oneWayNanos;

            if (nanos == 0 && waiting.isEmpty()) {
                packet.run();
            } else {
                waiting.add(packet);
                context.executor().schedule(() -> waiting.remove().run(), nanos, TimeUnit.NANOSECONDS);
            }
        }
    }
}
