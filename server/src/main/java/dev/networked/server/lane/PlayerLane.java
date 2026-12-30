package dev.networked.server.lane;

import dev.networked.server.RateLimiter;
import dev.networked.server.ServerConfig;
import dev.networked.server.mixin.MinecraftServerInvoker;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.handling.QueuedPacket;

/**
 * Lets players act in the middle of a slow tick.
 *
 * <p>Vanilla handles packets only right before the whole world ticks. The lane also handles them as soon as they arrive between
 * two ticks, and at <em>safe points</em> during one:
 * between two entities or two block entities, where the world is never half-way through a change. It does not need to
 * know what a packet does, so it works the same for every action and for the packets of other mods.
 *
 * <p>It cannot interrupt one entity, or one mod, that takes long all by itself.
 */
public final class PlayerLane {
    /** How often the lane looks for work. Safe points can come many thousand times per tick. */
    private static final long INTERVAL_NANOS = 2_000_000L;

    /**
     * The world goes on after this long, and the rest waits for the next safe point. Otherwise a client that sends packets
     * faster than the server handles them would keep the tick from ever ending.
     */
    private static final long MOST_NANOS_AT_ONCE = 10_000_000L;

    /**
     * How often one player's actions send their results at once. Far more than anyone needs, but sending costs much more
     * than most packets. The results of any further actions are sent with the next tick, as in vanilla.
     */
    public static final int RESULTS_AT_ONCE = 200;

    public static final int RESULTS_PER_SECOND = 100;

    private record Origin(ServerGamePacketListenerImpl sender, Packet<?> packet) {}

    /** The packet that a network thread is handling right now. Everything it queues belongs to that packet. */
    private static final ThreadLocal<Origin> ORIGIN = new ThreadLocal<>();

    private static final Queue<LaneTask> WAITING = new ConcurrentLinkedQueue<>();

    // The fields below belong to the server thread.
    private static long nextLook;
    private static boolean busy;
    private static boolean everySafePoint;

    /** Nanoseconds spent on packets since the latest safe point. */
    private static long packetTime;

    private PlayerLane() {}

    /** For stress tests: looks for work at every safe point, however soon after the last one. */
    public static void useEverySafePoint(boolean every) {
        everySafePoint = every;
    }

    /** Network thread. */
    public static void handling(ServerGamePacketListenerImpl sender, Packet<?> packet, Runnable handler) {
        if (PacketKind.of(packet) == PacketKind.ACTION) {
            TickDebt debt = ((PlayerTicks.Owner) sender).networked$debt();
            debt.onAction(System.nanoTime());
        }

        ((PlayerTicks.Owner) sender).networked$chunksAhead().onPacket(packet);
        ORIGIN.set(new Origin(sender, packet));

        try {
            handler.run();
        } finally {
            ORIGIN.remove();
        }
    }

    /** Any thread. Called for everything but packets that is queued for the server thread. */
    public static TickTask wrap(TickTask task, Runnable work) {
        Origin origin = ORIGIN.get();

        if (origin == null) {
            return task;
        }

        if (!ServerConfig.PLAYER_LANE.get()) {
            return new TickTask(task.getTick(), () -> PlayerTime.run(work));
        }

        return enqueue(origin, task.getTick(), work);
    }

    /** Any thread. Called for every packet that is queued for the main thread, also on the client's side. */
    public static QueuedPacket wrap(QueuedPacket packet) {
        Origin origin = ORIGIN.get();

        if (origin == null) {
            return packet;
        }

        if (!ServerConfig.PLAYER_LANE.get()) {
            return () -> PlayerTime.run(packet::handle);
        }

        MinecraftServer server = origin.sender().player.level().getServer();
        LaneTask laneTask = enqueue(origin, server.getTickCount(), packet::handle);

        // Vanilla only looks at its packets when the next tick begins. This wakes the server up if it is waiting for that.
        server.schedule(laneTask);

        return laneTask;
    }

    private static LaneTask enqueue(Origin origin, int tick, Runnable work) {
        LaneTask laneTask = new LaneTask(tick, work, origin.sender(), origin.packet());
        WAITING.add(laneTask);

        return laneTask;
    }

    /** Server thread. The world must not be in the middle of a change. */
    public static void safePoint(ServerLevel level) {
        MinecraftServer server = level.getServer();

        // Pistons behave differently while a level handles its block ticks, so packets must not be handled then.
        if (busy || level.isHandlingTick() || !server.isSameThread()) {
            return;
        }

        long now = System.nanoTime();
        boolean isTooSoon = now - nextLook < 0;

        if (isTooSoon && !everySafePoint) {
            return;
        }

        busy = true;
        long countedBefore = Cost.extraTicks + Cost.results;
        packetTime = 0;

        try {
            // First the time that has passed, then what players did in it.
            PlayerTicks.catchUp(server, now);
            runWaiting(server);
        } finally {
            busy = false;
            long end = System.nanoTime();
            nextLook = end + INTERVAL_NANOS;

            // Looking is what remains after the packets themselves and what was counted elsewhere in the meantime.
            long countedElsewhere = Cost.extraTicks + Cost.results - countedBefore;
            Cost.looking += end - now - packetTime - countedElsewhere;
        }
    }

    private static void runWaiting(MinecraftServer server) {
        Set<ServerGamePacketListenerImpl> heldSenders = new HashSet<>();
        Iterator<LaneTask> tasks = WAITING.iterator();
        long start = System.nanoTime();

        while (tasks.hasNext() && System.nanoTime() - start < MOST_NANOS_AT_ONCE) {
            LaneTask task = tasks.next();

            if (task.isDone()) {
                tasks.remove();
                continue;
            }

            boolean isFree = task.kind == PacketKind.UPKEEP;

            // One player's packets always stay in order, so whatever follows a held packet is held too.
            if (!isFree && (task.kind == PacketKind.WAITS || heldSenders.contains(task.sender))) {
                heldSenders.add(task.sender);
                continue;
            }

            runTask(server, task);

            if (task.isDone()) {
                tasks.remove();
            } else {
                heldSenders.add(task.sender);
            }
        }
    }

    /** An error in one task must not stop the server. */
    static void runTask(MinecraftServer server, LaneTask task) {
        ((MinecraftServerInvoker) server).networked$doRunTask(task);
    }

    /** Whether its sender has to wait for a chunk first. */
    static boolean mustWait(LaneTask task) {
        HeldPackets heldPackets = ((PlayerTicks.Owner) task.sender).networked$heldPackets();
        return task.kind != PacketKind.UPKEEP && heldPackets.holds(task);
    }

    static void perform(LaneTask task, Runnable work) {
        // Also when vanilla's queue gets here first, so that results never wait for the next tick.
        if (task.kind != PacketKind.ACTION && task.kind != PacketKind.WAITS || !maySendResults(task.sender)) {
            handle(work);
        } else {
            Results.sendAfter(task.sender, () -> handle(work));
        }
    }

    private static boolean maySendResults(ServerGamePacketListenerImpl sender) {
        RateLimiter limiter = ((PlayerTicks.Owner) sender).networked$resultsLimiter();
        return limiter.tryAcquire(System.nanoTime());
    }

    private static void handle(Runnable work) {
        long start = System.nanoTime();
        PlayerTime.run(work);
        packetTime += System.nanoTime() - start;
    }

    @SubscribeEvent
    static void beforeLevel(LevelTickEvent.Pre event) {
        atEdge(event);
    }

    @SubscribeEvent
    static void afterLevel(LevelTickEvent.Post event) {
        atEdge(event);
    }

    private static void atEdge(LevelTickEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            safePoint(level);
        }
    }

    /** Drops what vanilla's queue has already run. */
    @SubscribeEvent
    static void afterTick(ServerTickEvent.Post event) {
        runHeld(event.getServer());
        WAITING.removeIf(LaneTask::isDone);
        Cost.onTick();
    }

    /** Vanilla's queue no longer has them, and {@link #runWaiting} leaves out some that have to wait for the end of a tick. */
    private static void runHeld(MinecraftServer server) {
        for (LaneTask task : WAITING) {
            if (task.isHeld()) {
                runTask(server, task);
            }
        }
    }

    @SubscribeEvent
    static void onServerStopped(ServerStoppedEvent event) {
        WAITING.clear();
    }
}
