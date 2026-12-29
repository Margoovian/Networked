package dev.networked.server.motion;

import dev.networked.common.protocol.MobPath;
import dev.networked.common.protocol.ServerTickPayload;
import dev.networked.server.ServerConfig;
import dev.networked.server.mixin.ChunkMapAccessor;
import dev.networked.server.mixin.TrackedEntityAccessor;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Finds out where mobs plan to walk, so that clients can show them walking there while the server is frozen. Main thread only.
 *
 * <p>Clients cannot find this out by themselves, because only the server knows what a mob wants. After that, they count on by
 * themselves which block is next, so only new plans have to be sent.
 */
public final class MobPaths {
    /** A client that has fewer blocks than this left gets the next part of a long path. */
    private static final int FEW_BLOCKS = MobPath.MOST_BLOCKS / 2;

    /** In blocks. Mobs stop a bit before the end of their path. */
    private static final double ARRIVED = 1.5;

    /** What clients know about a mob. They have the blocks of {@code plan} up to {@code end}. */
    private record SentPath(Path plan, int end, MobPath path) {}

    /** Mobs without a plan are left out. */
    private static Map<Mob, SentPath> sentPaths = new IdentityHashMap<>();

    private static Map<ServerPlayer, List<MobPath>> unsentPaths = new IdentityHashMap<>();

    private MobPaths() {}

    /** What each player has to be told about this tick. */
    public static Map<ServerPlayer, List<MobPath>> takeUnsent() {
        Map<ServerPlayer, List<MobPath>> unsent = unsentPaths;

        if (!unsent.isEmpty()) {
            unsentPaths = new IdentityHashMap<>();
        }

        return unsent;
    }

    /** Early, so that the message about this tick can take the paths along. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void afterTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        if (!isAnyoneListening(event.getServer())) {
            sentPaths = new IdentityHashMap<>();
            return;
        }

        if (!isOn() && sentPaths.isEmpty()) {
            return;
        }

        // A new map each time, so that mobs which are gone do not stay in it.
        Map<Mob, SentPath> knownPaths = new IdentityHashMap<>();

        for (ServerLevel level : event.getServer().getAllLevels()) {
            for (Object tracked : ((ChunkMapAccessor) level.getChunkSource().chunkMap).networked$getEntityMap().values()) {
                TrackedEntityAccessor tracker = (TrackedEntityAccessor) tracked;

                if (tracker.networked$getEntity() instanceof Mob mob && !tracker.networked$getSeenBy().isEmpty()) {
                    update(mob, tracker, knownPaths);
                }
            }
        }

        sentPaths = knownPaths;
    }

    private static boolean isAnyoneListening(MinecraftServer server) {
        return server.getPlayerList().getPlayers().stream().anyMatch(ServerTickPayload::isKnownTo);
    }

    private static void update(Mob mob, TrackedEntityAccessor tracker, Map<Mob, SentPath> knownPaths) {
        SentPath sent = sentPaths.get(mob);
        Path plan = planOf(mob);

        if (sent == null && plan == null) {
            return;
        }

        if (sent == null || !isStillRight(sent, plan, mob)) {
            sent = plan == null ? null : describe(mob, plan);
            MobPath path = sent == null ? MobPath.none(mob.getId()) : sent.path();

            for (ServerPlayerConnection connection : tracker.networked$getSeenBy()) {
                sendLater(connection.getPlayer(), path);
            }
        }

        if (sent != null) {
            knownPaths.put(mob, sent);
        }
    }

    /** A player who has just come to see the mob missed what was sent before. */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getTarget() instanceof Mob mob) {
            SentPath sent = sentPaths.get(mob);

            if (sent != null) {
                // Not as it was sent then, because the mob has walked on.
                sendLater(player, describe(mob, sent.plan()).path());
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        sentPaths = new IdentityHashMap<>();
        unsentPaths = new IdentityHashMap<>();
    }

    private static void sendLater(ServerPlayer player, MobPath path) {
        unsentPaths.computeIfAbsent(player, key -> new ArrayList<>()).add(path);
    }

    @Nullable
    private static Path planOf(Mob mob) {
        Path plan = mob.getNavigation().getPath();
        boolean isUsable = plan != null && plan.getNodeCount() > 0 && !mob.isPassenger() && isOn();

        return isUsable ? plan : null;
    }

    private static int targetOf(Mob mob) {
        LivingEntity target = mob.getTarget();
        return target == null ? MobPath.NO_TARGET : target.getId();
    }

    /** From the block that the mob comes from. */
    private static SentPath describe(Mob mob, Path plan) {
        int next = plan.getNextNodeIndex();
        int first = Math.max(next - 1, 0);
        int end = Math.min(first + MobPath.MOST_BLOCKS, plan.getNodeCount());
        List<BlockPos> blocks = new ArrayList<>(end - first);

        for (int index = first; index < end; index++) {
            blocks.add(plan.getNodePos(index));
        }

        return new SentPath(plan, end, new MobPath(mob.getId(), targetOf(mob), next > 0, blocks));
    }

    /** Runs for every mob in every tick. Vanilla keeps the same {@link Path} for as long as the plan is the same. */
    private static boolean isStillRight(SentPath sent, @Nullable Path plan, Mob mob) {
        if (plan == null) {
            // Vanilla forgets a path once the mob is there. Clients should not, or they would guess that it walks on.
            List<BlockPos> blocks = sent.path().blocks();
            return isOn() && blocks.get(blocks.size() - 1).closerToCenterThan(mob.position(), ARRIVED);
        }

        if (plan != sent.plan() || targetOf(mob) != sent.path().targetId()) {
            return false;
        }

        int blocksLeft = sent.end() - plan.getNextNodeIndex();
        return sent.end() == plan.getNodeCount() || sent.end() < plan.getNodeCount() && blocksLeft >= FEW_BLOCKS;
    }

    private static boolean isOn() {
        return ServerConfig.SEND_MOB_PATHS.get();
    }
}
