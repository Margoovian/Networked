package dev.networked.server.lane;

import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Prepares the chunks that vanilla looks at when it moves or ticks a player. It would wait for those that are not there. */
final class Destination {
    /**
     * In blocks. Nobody gets this far with one packet. Mods with moving ships store the blocks of a ship very far away, and
     * their clients may send places there.
     */
    private static final double FAR = 32;

    /** In blocks. Vanilla also looks at the blocks next to the ones that the player touches. */
    private static final double MARGIN = 1.01;

    private static final int TICKET_TICKS = 20;

    /**
     * Keeps a chunk loading until the player gets there. Vanilla only loads what is around the place where it last handled a
     * movement, so after a teleport nothing else would ask for the chunk.
     */
    private static final TicketType<ChunkPos> TICKET = TicketType.create("networked_destination", Comparator.comparingLong(ChunkPos::toLong), TICKET_TICKS);

    private Destination() {}

    /** Whether the packet can be handled without waiting. If not, the missing chunks are asked for. */
    static boolean prepare(ServerGamePacketListenerImpl sender, Packet<?> packet) {
        // Vanilla ignores movements in both cases.
        boolean isLeaving = !sender.isAcceptingMessages();
        boolean isBeingTeleported = ((ServerGamePacketListenerImplAccessor) sender).networked$getAwaitedPosition() != null;

        if (isLeaving || isBeingTeleported) {
            return true;
        }

        ServerPlayer player = sender.player;

        if (((PlayerTicks.Owner) sender).networked$arrival().isInEndPortal(player)) {
            return false;
        }

        if (packet instanceof ServerboundMovePlayerPacket move) {
            return prepare(player, move.getX(player.getX()), move.getZ(player.getZ()));
        }

        if (packet instanceof ServerboundMoveVehiclePacket move) {
            return prepare(player.getRootVehicle(), move.getX(), move.getZ());
        }

        return true;
    }

    /** The same for a tick of a player who stays there. */
    static boolean prepare(ServerPlayer player) {
        return prepare(player, player.getX(), player.getZ());
    }

    /** The same for everything up to that many blocks away. */
    static boolean prepareAround(ServerLevel level, BlockPos position, int distance) {
        return prepare(level.getChunkSource(), new AABB(position).inflate(distance));
    }

    private static boolean prepare(Entity mover, double x, double z) {
        Vec3 way = new Vec3(x - mover.getX(), 0, z - mover.getZ());
        boolean isNear = way.length() < FAR;

        // Also stops at coordinates that are not numbers.
        if (!isNear || !(mover.level().getChunkSource() instanceof ServerChunkCache chunks)) {
            return true;
        }

        return prepare(chunks, mover.getBoundingBox().expandTowards(way).inflate(MARGIN));
    }

    private static boolean prepare(ServerChunkCache chunks, AABB area) {
        int lastX = SectionPos.posToSectionCoord(area.maxX);
        int lastZ = SectionPos.posToSectionCoord(area.maxZ);
        boolean isReady = true;

        for (int chunkX = SectionPos.posToSectionCoord(area.minX); chunkX <= lastX; chunkX++) {
            for (int chunkZ = SectionPos.posToSectionCoord(area.minZ); chunkZ <= lastZ; chunkZ++) {
                if (chunks.getChunkNow(chunkX, chunkZ) == null) {
                    ChunkPos missing = new ChunkPos(chunkX, chunkZ);
                    chunks.addRegionTicket(TICKET, missing, 0, missing);
                    isReady = false;
                }
            }
        }

        return isReady;
    }
}
