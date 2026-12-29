package dev.networked.server.lane;

import com.mojang.logging.LogUtils;
import dev.networked.server.RateLimiter;
import java.util.List;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.event.EventHooks;
import org.slf4j.Logger;

/**
 * Keeps players ticking 20 times a second while the world ticks more slowly.
 *
 * <p>Everything a player does over time is counted in the player's own ticks: eating, drawing a bow, attack strength, item
 * cooldowns, effects, and the player timers of other mods. So one rule covers all of them.
 */
public final class PlayerTicks {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Only players who do something can notice their own timers, so the others get what is left over. */
    private static final long KEPT_FOR_ACTIVE_NANOS = TickBudget.MOST_SAVED_NANOS / 2;

    /** Has what Networked keeps for its player. Implemented by the packet listener. */
    public interface Owner {
        TickDebt networked$debt();

        RateLimiter networked$resultsLimiter();

        HeldPackets networked$heldPackets();

        Arrival networked$arrival();
    }

    private static final TickBudget BUDGET = new TickBudget(System.nanoTime());
    private static boolean extra;
    private static int turn;

    private PlayerTicks() {}

    /** Whether the player tick that is running now was added by this class. */
    public static boolean isExtra() {
        return extra;
    }

    /** Called at the start of every tick that vanilla gives a player's connection. */
    public static void onTick(ServerGamePacketListenerImpl connection) {
        TickDebt debt = ((Owner) connection).networked$debt();
        debt.onVanillaTick(System.nanoTime(), nanosPerTick(connection.player.level().getServer()));
    }

    /** Called again and again while a singleplayer game is paused, when nobody misses any ticks. */
    public static void onPaused(MinecraftServer server) {
        long now = System.nanoTime();

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ((Owner) player.connection).networked$debt().skipTo(now);
        }
    }

    static void catchUp(MinecraftServer server, long now) {
        BUDGET.fill(now);

        if (!PlayerTime.isOn() || server.tickRateManager().isSprinting()) {
            return;
        }

        List<ServerPlayer> players = List.copyOf(server.getPlayerList().getPlayers());
        int first = nextFirstIndex(players.size());

        catchUpPlayers(server, players, first, now, true);
        catchUpPlayers(server, players, first, now, false);
    }

    /** Gives the active or the inactive players the ticks they are due, as long as the budget lasts. */
    private static void catchUpPlayers(MinecraftServer server, List<ServerPlayer> players, int first, long now, boolean active) {
        long kept = active ? 0 : KEPT_FOR_ACTIVE_NANOS;

        for (int i = 0; i < players.size() && BUDGET.left() > kept; i++) {
            ServerPlayer player = players.get((first + i) % players.size());
            TickDebt debt = ((Owner) player.connection).networked$debt();

            if (debt.isActive(now) != active) {
                continue;
            }

            while (BUDGET.left() > kept && debt.isDue(now, nanosPerTick(server)) && canTick(player)) {
                makeUpTick(player, debt);
            }
        }
    }

    /** Starts with another player each time, or the last ones would never get anything when the time runs out. */
    private static int nextFirstIndex(int playerCount) {
        if (playerCount == 0) {
            return 0;
        }

        int first = Math.floorMod(turn, playerCount);
        turn++;

        return first;
    }

    private static void makeUpTick(ServerPlayer player, TickDebt debt) {
        debt.paid();
        Cost.ticksMadeUp++;

        long start = System.nanoTime();
        extra = true;

        try {
            Results.sendAfter(player.connection, () -> tick(player));
        } catch (Exception exception) {
            debt.stop();
            kick(player, exception);
        } finally {
            extra = false;
            BUDGET.spend(System.nanoTime() - start);
        }
    }

    /**
     * What {@code ServerConnectionListener.tick} does when a player's tick fails. Without this, whatever is wrong with one
     * player would stop the whole server.
     */
    private static void kick(ServerPlayer player, Exception exception) {
        Connection connection = player.connection.getConnection();

        if (connection.isMemoryConnection()) {
            throw new ReportedException(CrashReport.forThrowable(exception, "Ticking memory connection"));
        }

        LOGGER.warn("Failed to tick {}", player.getPlainTextName(), exception);

        Component reason = Component.literal("Internal server error");
        connection.send(new ClientboundDisconnectPacket(reason), PacketSendListener.thenRun(() -> connection.disconnect(reason)));
        connection.setReadOnly();
    }

    private static boolean canTick(ServerPlayer player) {
        return Results.isPlaying(player) && !player.isFakePlayer() && !player.isDeadOrDying();
    }

    /** What {@code ServerLevel.tickNonPassenger} and then {@code ServerConnectionListener.tick} do. */
    private static void tick(ServerPlayer player) {
        player.setOldPosAndRot();
        player.tickCount++;

        long start = System.nanoTime();

        if (!EventHooks.fireEntityTickPre(player).isCanceled()) {
            player.tick();
            EventHooks.fireEntityTickPost(player);
        }

        if (canTick(player)) {
            player.connection.tick();
        }

        Cost.extraTicks += System.nanoTime() - start;
    }

    private static long nanosPerTick(MinecraftServer server) {
        return server.tickRateManager().nanosecondsPerTick();
    }
}
