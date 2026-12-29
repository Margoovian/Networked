package dev.networked.server.lane;

import dev.networked.server.ServerConfig;
import java.util.Optional;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Lets a teleported player wait for the chunks around them, instead of the whole server.
 *
 * <p>The player is at the destination at once, so other mods see the right place, but does not tick there yet. Their packets
 * wait in {@link HeldPackets}. Server thread only.
 */
public final class Arrival {
    /** After this long, something is wrong with a chunk, and vanilla may deal with it. */
    static final long LONGEST_WAIT_NANOS = 10_000_000_000L;

    /** When the player began to wait, or 0. */
    private long waitingSince;

    /** Whether this player may stand in a chunk that is not ready. */
    public static boolean canWait(ServerPlayer player) {
        return ServerConfig.HOLD_AT_MISSING_CHUNKS.get() && !(player instanceof FakePlayer);
    }

    /** Whether the player can tick without waiting for a chunk. If not, the missing chunks are asked for. */
    public boolean isOver(ServerPlayer player) {
        if (!canWait(player) || Destination.prepare(player)) {
            this.waitingSince = 0;
            return true;
        }

        requestView(player);
        long now = System.nanoTime();

        if (this.waitingSince == 0) {
            this.waitingSince = now;
        }

        return now - this.waitingSince > LONGEST_WAIT_NANOS;
    }

    /** Vanilla only does this when it handles the player's next movement, which is held until the nearest chunks are there. */
    private static void requestView(ServerPlayer player) {
        boolean isKnown = player.getLastSectionPos().equals(SectionPos.of(player));

        if (!isKnown) {
            player.serverLevel().getChunkSource().move(player);
        }
    }

    /** Whether the entity is not a player who waits. */
    public static boolean mayTick(Entity entity) {
        boolean isConnected = entity instanceof ServerPlayer player && player.connection != null;

        return !isConnected || isOverFor((ServerPlayer) entity);
    }

    private static boolean isOverFor(ServerPlayer player) {
        return ((PlayerTicks.Owner) player.connection).networked$arrival().isOver(player);
    }

    /**
     * Vanilla keeps the place of the block that the player stood on, and looks there in the new dimension too. That is
     * somewhere else, so the server would wait for a chunk that nobody needs.
     */
    @SubscribeEvent
    public static void afterChangingDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        event.getEntity().mainSupportingBlockPos = Optional.empty();
    }
}
