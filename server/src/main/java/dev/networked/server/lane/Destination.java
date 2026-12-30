package dev.networked.server.lane;

import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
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
    /** In blocks. Nobody gets this far with one packet. */
    private static final double FAR = 32;

    /** In blocks. Vanilla also looks at the blocks next to the ones that the player touches. */
    private static final double MARGIN = 1.01;

    private static final int TICKET_TICKS = 20;

    /**
     * Keeps a chunk loading until the player gets there. Vanilla only loads what is around the place where it last handled a
     * movement, so after a teleport nothing else would ask for the chunk.
     */
    private static final TicketType TICKET = new TicketType(TICKET_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED);

    private Destination() {}

    /** Whether the packet can be handled without waiting. If not, the missing chunks are asked for. */
    static boolean prepare(ServerGamePacketListenerImpl sender, Packet<?> packet) {
        boolean isLeaving = !sender.isAcceptingMessages();
        boolean isBeingTeleported = ((ServerGamePacketListenerImplAccessor) sender).networked$getAwaitedPosition() != null;
        boolean isConfirmation = packet instanceof ServerboundAcceptTeleportationPacket;

        // Vanilla ignores movements in both cases, but moves the player as soon as their client confirms the teleport.
        if (isLeaving || (isBeingTeleported && !isConfirmation)) {
            return true;
        }

        ServerPlayer player = sender.player;

        if (((PlayerTicks.Owner) sender).networked$arrival().isInEndPortal(player)) {
            return false;
        }

        return switch (packet) {
            case ServerboundAcceptTeleportationPacket confirmation -> prepare(player, confirmation.x(), confirmation.z());
            case ServerboundMovePlayerPacket move -> prepare(player, move.getX(player.getX()), move.getZ(player.getZ()));
            case ServerboundMoveVehiclePacket move -> prepare(player.getRootVehicle(), move.movingTo().position().x, move.movingTo().position().z);
            default -> true;
        };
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
                    chunks.addTicketWithRadius(TICKET, new ChunkPos(chunkX, chunkZ), 0);
                    isReady = false;
                }
            }
        }

        return isReady;
    }
}
