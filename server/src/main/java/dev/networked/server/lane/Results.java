package dev.networked.server.lane;

import dev.networked.server.compat.Ships;
import dev.networked.server.mixin.ChunkMapAccessor;
import dev.networked.server.mixin.ServerGamePacketListenerImplAccessor;
import dev.networked.server.mixin.TrackedEntityAccessor;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;

/** Sends what a player's action changed as soon as it is done. Vanilla sends most of it with the next tick. */
public final class Results {
    /** Further than a player can reach. What happens beyond is still sent with the next tick. */
    private static final double RANGE = 8;

    // Server thread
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
        depth++;
        try {
            work.run();
        } finally {
            depth--;
        }
        if (depth == 0) {
            if (isPlaying(actor.player)) {
                long start = System.nanoTime();
                send(actor);
                Cost.results += System.nanoTime() - start;
            }
            CHANGED_CHUNKS.clear(); // Vanilla sends the rest.
        }
    }

    static boolean isPlaying(ServerPlayer player) {
        return !player.hasDisconnected() && !player.isRemoved() && !player.isChangingDimension();
    }

    private static void send(ServerGamePacketListenerImpl actor) {
        ServerPlayer player = actor.player;
        CHANGED_CHUNKS.forEach((holder, level) -> {
            var chunk = holder.getTickingChunk();
            if (chunk != null) {
                holder.broadcastChanges(chunk);
            }
        });
        // The blocks have to arrive first: on this, the client drops its own guess and shows what it was told.
        var access = (ServerGamePacketListenerImplAccessor) actor;
        if (access.networked$getAck() > -1) {
            actor.send(new ClientboundBlockChangedAckPacket(access.networked$getAck()));
            access.networked$setAck(-1);
        }
        player.containerMenu.broadcastChanges();
        ServerLevel level = player.serverLevel();
        var tracked = ((ChunkMapAccessor) level.getChunkSource().chunkMap).networked$getEntityMap();
        for (Entity entity : level.getEntities((Entity) null, player.getBoundingBox().inflate(RANGE), Results::hasNews)) {
            // On a ship, positions are sent as seen from where the ship was before, which fits only at the next tick.
            if (Ships.isOnMovingShip(entity)) {
                continue;
            }
            if (tracked.get(entity.getId()) instanceof TrackedEntityAccessor tracker) {
                tracker.networked$getServerEntity().sendChanges();
            }
        }
        // During a tick, vanilla holds everything back until the end.
        for (ServerPlayer other : level.players()) {
            other.connection.getConnection().flushChannel();
        }
    }

    private static boolean hasNews(Entity entity) {
        return entity.getEntityData().isDirty() || entity.hasImpulse || entity.hurtMarked || entity.isVehicle();
    }
}
