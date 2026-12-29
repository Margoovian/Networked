package dev.networked.server.lane;

import dev.networked.server.compat.Ships;
import dev.networked.server.mixin.ChunkMapAccessor;
import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import dev.networked.server.mixin.TrackedEntityAccessor;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/** Sends what a player's action changed as soon as it is done. Vanilla sends most of it with the next tick. */
public final class Results {
    /** In blocks, further than a player can reach. What happens beyond is still sent with the next tick. */
    private static final double RANGE = 8;

    private static final int NOTHING_TO_ACKNOWLEDGE = -1;

    // The fields below belong to the server thread.

    /** How many actions are running inside each other. Only the outermost one sends. */
    private static int depth;

    private static final Map<ChunkHolder, ServerLevel> CHANGED_CHUNKS = new LinkedHashMap<>();

    private Results() {}

    /** Called whenever a block changes that clients have to be told about. */
    public static void onBlockChanged(ServerLevel level, ChunkHolder chunk) {
        if (depth > 0 && level.getServer().isSameThread()) {
            CHANGED_CHUNKS.put(chunk, level);
        }
    }

    static void sendAfter(ServerGamePacketListenerImpl actor, Runnable work) {
        try {
            run(work);

            if (depth == 0 && isPlaying(actor.player)) {
                long start = System.nanoTime();
                send(actor);
                Cost.results += System.nanoTime() - start;
            }
        } finally {
            if (depth == 0) {
                // Vanilla sends the rest. Also after an error, or the chunks would keep their whole world in memory.
                CHANGED_CHUNKS.clear();
            }
        }
    }

    private static void run(Runnable work) {
        depth++;

        try {
            work.run();
        } finally {
            depth--;
        }
    }

    static boolean isPlaying(ServerPlayer player) {
        return !player.hasDisconnected() && !player.isRemoved() && !player.isChangingDimension();
    }

    private static void send(ServerGamePacketListenerImpl actor) {
        ServerPlayer player = actor.player;

        // The blocks have to arrive first: on the acknowledgement, the client drops its own guess and shows what it was told.
        sendChangedBlocks();
        acknowledgeAction(actor);
        player.containerMenu.broadcastChanges();

        ServerLevel level = player.serverLevel();
        sendNearbyEntities(player, level);
        flushConnections(level);
    }

    private static void sendChangedBlocks() {
        CHANGED_CHUNKS.forEach((holder, level) -> {
            LevelChunk chunk = holder.getTickingChunk();

            if (chunk != null) {
                holder.broadcastChanges(chunk);
            }
        });
    }

    private static void acknowledgeAction(ServerGamePacketListenerImpl actor) {
        ServerGamePacketListenerImplAccessor access = (ServerGamePacketListenerImplAccessor) actor;
        int sequence = access.networked$getAck();

        if (sequence > NOTHING_TO_ACKNOWLEDGE) {
            actor.send(new ClientboundBlockChangedAckPacket(sequence));
            access.networked$setAck(NOTHING_TO_ACKNOWLEDGE);
        }
    }

    private static void sendNearbyEntities(ServerPlayer player, ServerLevel level) {
        Int2ObjectMap<?> trackedEntities = ((ChunkMapAccessor) level.getChunkSource().chunkMap).networked$getEntityMap();
        AABB area = player.getBoundingBox().inflate(RANGE);

        for (Entity entity : level.getEntities((Entity) null, area, Results::hasNews)) {
            // On a ship, positions are sent as seen from where the ship was before, which fits only at the next tick.
            if (Ships.isOnMovingShip(entity)) {
                continue;
            }

            if (trackedEntities.get(entity.getId()) instanceof TrackedEntityAccessor tracker) {
                tracker.networked$getServerEntity().sendChanges();
            }
        }
    }

    /** During a tick, vanilla holds everything back until the end. */
    private static void flushConnections(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            player.connection.getConnection().flushChannel();
        }
    }

    private static boolean hasNews(Entity entity) {
        return entity.getEntityData().isDirty() || entity.hasImpulse || entity.hurtMarked || entity.isVehicle();
    }
}
