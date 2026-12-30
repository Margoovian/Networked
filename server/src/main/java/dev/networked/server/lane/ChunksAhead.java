package dev.networked.server.lane;

import dev.networked.common.protocol.FieldOfViewPayload;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Course.Sighting;
import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Loads the chunks that a fast player is about to reach before those beside and behind them.
 *
 * <p>Vanilla loads a circle around the player, nearest chunks first and only four at a time. A fast player gets to its edge
 * before the circle is done. This asks for an arrow instead: the way ahead as its tip, and what the player sees beside it. The
 * more time there is, the more it widens, up to all that the player sees.
 *
 * <p>It only adds tickets, like vanilla's own for players, and leaves the loading itself alone, so it also works with mods
 * that replace that.
 */
public final class ChunksAhead {
    /** In blocks per second. Faster than sprinting and jumping. Vanilla is quick enough for anyone slower. */
    private static final double SLOWEST = 10;

    /** How far ahead to look at most, unless the view distance of the player ends before. */
    private static final double MOST_SECONDS_AHEAD = 3;

    /**
     * How far ahead to look for every second that the player has gone straight on. Whoever keeps turning would never get to
     * the chunks far ahead, and would miss those beside them instead.
     */
    private static final double WAY_PER_SECOND_STRAIGHT = 0.25;

    /** The same, while there is time for it. */
    private static final double SAFE_WAY_PER_SECOND_STRAIGHT = 0.5;

    /** What is beside the way has to wait until the way is there for this long. */
    private static final double SAFE_SECONDS = 2;

    /** One block to the side counts like this many ahead, which makes the arrow pointed. */
    private static final double SIDEWAYS = 2;

    /** In blocks. The way touches no chunk whose middle is further from it: half the diagonal of a chunk. */
    private static final double BESIDE_WAY = SectionPos.SECTION_HALF_SIZE * Math.sqrt(2);

    /** Keeps the nearest ones first, and the rest of the view from waiting too long. */
    private static final int MOST_MISSING_ON_WAY = 8;

    private static final int MOST_MISSING_ASIDE = 32;

    /** The same as vanilla's tickets for players. The chunks next to the way come along: one is shown, the second is made. */
    private static final int WAY_LEVEL = ChunkLevel.byStatus(FullChunkStatus.ENTITY_TICKING);

    /** Just enough to be shown. Vanilla's loader takes these after the ones on the way. */
    private static final int ASIDE_LEVEL = ChunkLevel.byStatus(FullChunkStatus.BLOCK_TICKING);

    /** Short, so that nothing is made for long on a way that the player has left. */
    private static final int TICKET_TICKS = 5;

    private static final TicketType TICKET = new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED);

    /** @param distance in blocks, along the way and to the side of it */
    private record Candidate(ChunkPos position, double distance, boolean isOnWay) {
        boolean isMissing(ServerChunkCache chunks) {
            return chunks.getChunkNow(this.position.x(), this.position.z()) == null;
        }
    }

    // Written by the network thread, so that they are up to date while the server is slow or holds the player's packets.
    private volatile @Nullable Course course;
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
            this.onMove(move.position().x, move.position().z);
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

    /** Server thread. */
    public void onTick(ServerPlayer player) {
        Course current = this.course;

        if (!ServerConfig.LOAD_CHUNKS_AHEAD.get() || current == null || !makesChunks(player)) {
            return;
        }

        boolean isBeingTeleported = ((ServerGamePacketListenerImplAccessor) player.connection).networked$getAwaitedPosition() != null;

        if (isBeingTeleported) {
            // What the client said before has nothing to do with the new place.
            this.course = null;
            return;
        }

        if (!current.isUsable(System.nanoTime())) {
            return;
        }

        Vec3 speed = current.speed();
        boolean isRealPlace = Double.isFinite(speed.length());

        if (isRealPlace && speed.length() > SLOWEST) {
            this.request(player, current, speed);
        }
    }

    /** As in vanilla. */
    private static boolean makesChunks(ServerPlayer player) {
        return !player.isSpectator() || player.level().getGameRules().get(GameRules.SPECTATORS_GENERATE_CHUNKS);
    }

    /** Asks for the nearest missing chunks, and keeps those in front of them. */
    private void request(ServerPlayer player, Course course, Vec3 speed) {
        ServerChunkCache chunks = player.level().getChunkSource();
        double secondsStraight = course.secondsStraight();

        // From where the server has the player, because everything up to the client's place is needed first.
        Vec3 toClient = new Vec3(course.latest().x() - player.getX(), 0, course.latest().z() - player.getZ());
        Vec3 way = toClient.add(speed.scale(Math.min(secondsStraight * WAY_PER_SECOND_STRAIGHT, MOST_SECONDS_AHEAD)));
        Vec3 safeWay = toClient.add(speed.scale(Math.min(secondsStraight * SAFE_WAY_PER_SECOND_STRAIGHT, MOST_SECONDS_AHEAD)));
        double safeLength = speed.length() * SAFE_SECONDS;

        View.Area seen = this.view.from(course.latest().x(), course.latest().z());
        List<Candidate> candidates = candidates(player, safeWay.normalize(), Math.max(safeWay.length(), safeLength), seen);

        boolean isSafe = candidates.stream().noneMatch(candidate -> candidate.isOnWay && candidate.distance < safeLength && candidate.isMissing(chunks));
        double wayLength = (isSafe ? safeWay : way).length();

        int missingOnWay = 0;
        int missingAside = 0;

        for (Candidate candidate : candidates) {
            boolean isWanted = candidate.isOnWay
                    ? missingOnWay < MOST_MISSING_ON_WAY && candidate.distance <= wayLength
                    : missingAside < MOST_MISSING_ASIDE && isSafe;

            if (!isWanted) {
                continue;
            }

            chunks.addTicket(new Ticket(TICKET, candidate.isOnWay ? WAY_LEVEL : ASIDE_LEVEL), candidate.position);

            if (!candidate.isMissing(chunks)) {
                continue;
            }

            if (candidate.isOnWay) {
                missingOnWay++;
            } else {
                missingAside++;
            }
        }
    }

    /** The chunks on the way and those that the player sees, nearest first. */
    private static List<Candidate> candidates(ServerPlayer player, Vec3 direction, double wayLength, View.Area seen) {
        List<Candidate> candidates = new ArrayList<>();

        player.getChunkTrackingView().forEach(position -> {
            double awayX = position.getMiddleBlockX() - player.getX();
            double awayZ = position.getMiddleBlockZ() - player.getZ();
            double along = awayX * direction.x + awayZ * direction.z;
            double aside = Math.abs(awayX * direction.z - awayZ * direction.x);

            boolean isInFront = along > -BESIDE_WAY;
            boolean isOnWay = aside <= BESIDE_WAY;
            double distance = Math.max(along, 0) + (isOnWay ? 0 : (aside - BESIDE_WAY) * SIDEWAYS);

            if (isInFront && (isOnWay ? distance <= wayLength : seen.contains(position))) {
                candidates.add(new Candidate(position, distance, isOnWay));
            }
        });

        candidates.sort(Comparator.comparingDouble(Candidate::distance));
        return candidates;
    }
}
