package dev.networked.server.lane;

import dev.networked.server.ServerConfig;
import java.util.Optional;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.jetbrains.annotations.Nullable;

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

    /** Where the player is in an end portal whose other side is not ready, or null. */
    @Nullable
    private Vec3 placeInEndPortal;

    private long inEndPortalSince;

    /** Whether this player may stand in a chunk that is not ready. */
    public static boolean canWait(ServerPlayer player) {
        return ServerConfig.HOLD_AT_MISSING_CHUNKS.get() && !(player instanceof FakePlayer);
    }

    /** Whether the player can tick without waiting for a chunk. If not, the missing chunks are asked for. */
    public boolean isOver(ServerPlayer player) {
        if (this.isInEndPortal(player)) {
            return false;
        }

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

    /**
     * Whether a player in an end portal can go into the End. If not, they stay where they are and do not tick. Vanilla would go
     * at once, and there is often lava right under the portal.
     */
    public boolean canEnterEnd(ServerPlayer player, ServerLevel end) {
        if (!this.isInEndPortal(player)) {
            this.placeInEndPortal = player.position();
            this.inEndPortalSince = System.nanoTime();
        }

        boolean hasWaitedTooLong = System.nanoTime() - this.inEndPortalSince > LONGEST_WAIT_NANOS;

        if (!PortalExit.prepareEndPortal(player, end) && !hasWaitedTooLong) {
            return false;
        }

        this.placeInEndPortal = null;
        return true;
    }

    /** Vanilla only does it when the player moves, which they do not while they wait in the portal. */
    public void enterEndIfReady(ServerPlayer player) {
        ServerLevel end = player.server.getLevel(Level.END);

        if (end != null && this.isInEndPortal(player) && this.canEnterEnd(player, end)) {
            player.changeDimension(end);
        }
    }

    /** False once something else has moved the player, who then does not go into the End any more. */
    boolean isInEndPortal(ServerPlayer player) {
        if (this.placeInEndPortal != null && !this.placeInEndPortal.equals(player.position())) {
            this.placeInEndPortal = null;
        }

        return this.placeInEndPortal != null;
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
