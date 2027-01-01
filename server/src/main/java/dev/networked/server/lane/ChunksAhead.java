package dev.networked.server.lane;

import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Course.Sighting;
import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import java.util.List;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Loads the chunks that a fast player is about to reach before those beside and behind them.
 *
 * <p>Vanilla puts every chunk in view in a queue, nearest first, and makes only four at a time. A fast player gets to the edge of
 * what is there before the rest is done. This only changes the order of that queue. Asking for more chunks at once, as on newer
 * Minecraft versions, makes things worse here: the server is already as busy as it can be, and what it has started for a way that
 * the player then leaves is wasted.
 */
public final class ChunksAhead {
    /** In blocks per second. Faster than sprinting and jumping. Vanilla is quick enough for anyone slower. */
    private static final double SLOWEST = 10;

    /** A chunk straight ahead counts as if it was this many times as far away, and the others are brought forward or put off alike. */
    private static final double AHEAD = 0.5;

    private static final double ASIDE = 0.7;

    private static final double BEHIND = 2;

    /** In chunks. What the player does not have on the screen counts as this much further away. */
    private static final double UNSEEN = 2;

    /** In chunks. Everything this close is needed wherever the player turns. */
    private static final int ALWAYS_NEAR = 2;

    /** Vanilla's queue of chunks around players. */
    public interface Queue {
        void networked$reorder(List<Aim> aims);
    }

    /** Where a fast player is going. Directions are of length one. */
    public record Aim(ChunkPos center, Vec3 from, Vec3 direction, View.Area seen) {
        int distanceTo(ChunkPos chunk) {
            return this.center.getChessboardDistance(chunk);
        }

        /** In chunks, as if the chunk was nearer or further away. */
        double place(ChunkPos chunk) {
            if (this.distanceTo(chunk) <= ALWAYS_NEAR) {
                return this.distanceTo(chunk);
            }

            double awayX = (chunk.getMiddleBlockX() - this.from.x) / SectionPos.SECTION_SIZE;
            double awayZ = (chunk.getMiddleBlockZ() - this.from.z) / SectionPos.SECTION_SIZE;
            double along = awayX * this.direction.x + awayZ * this.direction.z;
            double aside = Math.abs(awayX * this.direction.z - awayZ * this.direction.x);

            double place = Math.abs(along) * (along > 0 ? AHEAD : BEHIND) + aside * ASIDE;
            return this.seen.contains(chunk) ? place : place + UNSEEN;
        }
    }

    // Written by the network thread, so that they are up to date while the server is slow or holds the player's packets.
    @Nullable
    private volatile Course course;

    private volatile View view = View.DEFAULT;

    /** Network thread. */
    void onPacket(Packet<?> packet) {
        if (packet instanceof ServerboundMovePlayerPacket move) {
            if (move.hasRotation()) {
                this.view = this.view.turnedTo(move.getYRot(0), move.getXRot(0));
            }

            if (move.hasPosition()) {
                this.onMove(move.getX(0), move.getZ(0));
            }
        } else if (packet instanceof ServerboundMoveVehiclePacket move) {
            this.onMove(move.getX(), move.getZ());
        }
    }

    /** Network thread. */
    public static void onFieldOfView(ServerPlayer player, FieldOfViewPayload payload) {
        ChunksAhead ahead = ((PlayerTicks.Owner) player.connection).networked$chunksAhead();
        ahead.view = ahead.view.withFieldOfView(payload.width(), payload.height());
    }

    private void onMove(double x, double z) {
        Sighting sighting = new Sighting(x, z, System.nanoTime());
        Course before = this.course;

        this.course = before == null ? Course.startingAt(sighting) : before.with(sighting);
    }

    /** Where the player is going, if that is fast enough to matter. Server thread. */
    @Nullable
    public static Aim aimOf(ServerPlayer player) {
        // Fake players of other mods may not have one.
        return player.connection == null ? null : ((PlayerTicks.Owner) player.connection).networked$chunksAhead().aim(player);
    }

    @Nullable
    private Aim aim(ServerPlayer player) {
        Course current = this.course;

        if (!ServerConfig.LOAD_CHUNKS_AHEAD.get() || current == null) {
            return null;
        }

        boolean isBeingTeleported = ((ServerGamePacketListenerImplAccessor) player.connection).networked$getAwaitedPosition() != null;

        if (isBeingTeleported) {
            // What the client said before has nothing to do with the new place.
            this.course = null;
            return null;
        }

        if (!current.isUsable(System.nanoTime())) {
            return null;
        }

        Vec3 speed = current.speed();
        boolean isRealPlace = Double.isFinite(speed.length());

        if (!isRealPlace || speed.length() <= SLOWEST) {
            return null;
        }

        // From where the server has the player, because everything up to the client's place is needed first.
        Vec3 toClient = new Vec3(current.latest().x() - player.getX(), 0, current.latest().z() - player.getZ());
        Vec3 direction = toClient.add(speed).normalize();
        View.Area seen = this.view.from(current.latest().x(), current.latest().z());

        return new Aim(player.getLastSectionPos().chunk(), player.position(), direction, seen);
    }

    /**
     * The place of a chunk in the queue.
     *
     * @param distance to the nearest player, which is its place in vanilla
     */
    public static int place(ChunkPos chunk, int distance, List<Aim> aims) {
        double place = Double.MAX_VALUE;
        boolean isForThem = false;

        for (Aim aim : aims) {
            place = Math.min(place, aim.place(chunk));
            isForThem |= aim.distanceTo(chunk) == distance;
        }

        // Somebody else is closer, and it must not come later for them.
        return (int) (isForThem ? place : Math.min(place, distance));
    }
}
