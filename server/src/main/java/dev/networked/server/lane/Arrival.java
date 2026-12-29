package dev.networked.server.lane;

import dev.networked.server.ServerConfig;
import java.util.Optional;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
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
        return ServerConfig.HOLD_AT_MISSING_CHUNKS.get() && !player.isFakePlayer();
    }

    /** Whether the player can tick without waiting for a chunk. If not, the missing chunks are asked for. */
    public boolean isOver(ServerPlayer player) {
        if (canWait(player) && this.isInEndPortal(player) && !this.isEndReady(player)) {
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
    boolean canEnterEnd(ServerPlayer player) {
        if (!this.isInEndPortal(player)) {
            this.placeInEndPortal = player.position();
            this.inEndPortalSince = System.nanoTime();
        }

        if (!this.isEndReady(player)) {
            return false;
        }

        this.placeInEndPortal = null;
        return true;
    }

    /** False once something else has moved the player, who then does not go into the End any more. */
    boolean isInEndPortal(ServerPlayer player) {
        if (this.placeInEndPortal != null && !this.placeInEndPortal.equals(player.position())) {
            this.placeInEndPortal = null;
            player.portalProcess = null;
        }

        return this.placeInEndPortal != null;
    }

    private boolean isEndReady(ServerPlayer player) {
        boolean hasWaitedTooLong = System.nanoTime() - this.inEndPortalSince > LONGEST_WAIT_NANOS;
        return PortalExit.prepareEndPortal(player) || hasWaitedTooLong;
    }

    /** Vanilla only does this when it handles the player's next movement, which is held until the nearest chunks are there. */
    private static void requestView(ServerPlayer player) {
        boolean isKnown = player.getLastSectionPos().equals(SectionPos.of(player));

        if (!isKnown) {
            player.serverLevel().getChunkSource().move(player);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void beforeTick(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer player && player.connection instanceof PlayerTicks.Owner owner && !owner.networked$arrival().isOver(player)) {
            event.setCanceled(true);
        }
    }

    /**
     * Vanilla keeps the place of the block that the player stood on, and looks there in the new dimension too. That is
     * somewhere else, so the server would wait for a chunk that nobody needs.
     */
    @SubscribeEvent
    static void afterChangingDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        event.getEntity().mainSupportingBlockPos = Optional.empty();
    }
}
