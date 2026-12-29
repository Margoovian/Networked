package dev.networked.server.lane;

import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.event.EventHooks;

/**
 * Keeps players ticking 20 times a second while the world ticks more slowly.
 *
 * <p>Everything a player does over time is counted in the player's own ticks: eating, drawing a bow, attack strength, item
 * cooldowns, effects, and the player timers of other mods. So one rule covers all of them.
 */
public final class PlayerTicks {
    /** Only players who do something can notice their own timers, so the others get what is left over. */
    private static final long KEPT_FOR_ACTIVE_NANOS = TickBudget.MOST_SAVED_NANOS / 2;

    /** Has the {@link TickDebt} of its player. Implemented by the packet listener. */
    public interface Owner {
        TickDebt networked$debt();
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
        debt.onVanillaTick(System.nanoTime(), nanosPerTick(connection.player.server));
    }

    static void catchUp(MinecraftServer server, long now) {
        BUDGET.fill(now);

        if (!PlayerTime.isOn() || server.tickRateManager().isSprinting()) {
            return;
        }

        List<ServerPlayer> players = List.copyOf(server.getPlayerList().getPlayers());
        catchUpPlayers(server, players, now, true);
        catchUpPlayers(server, players, now, false);
    }

    /** Gives the active or the inactive players the ticks they are due, as long as the budget lasts. */
    private static void catchUpPlayers(MinecraftServer server, List<ServerPlayer> players, long now, boolean active) {
        long kept = active ? 0 : KEPT_FOR_ACTIVE_NANOS;
        int first = nextFirstIndex(players.size());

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
        } finally {
            extra = false;
            BUDGET.spend(System.nanoTime() - start);
        }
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
