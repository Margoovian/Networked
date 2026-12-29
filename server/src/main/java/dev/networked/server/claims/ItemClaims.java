package dev.networked.server.claims;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.ServerConfig;
import dev.networked.server.compat.Ships;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * Connects the {@link ClaimTable} to the running server.
 *
 * <p>Items only ever change hands on the server thread. The network thread reads and writes the table, never the world.
 */
public final class ItemClaims {
    /** Items slide and players move between what the client saw and what the server sees. */
    private static final double TOLERANCE = 0.5;
    private static final AttributeKey<ClaimLimiter> LIMITER = AttributeKey.valueOf("networked:claim_limiter");
    private static final ClaimTable TABLE = new ClaimTable();

    /** Server thread. The item being given to its holder right now, for which the reservation must not get in the way. */
    @Nullable
    private static ItemEntity handingOver;

    private ItemClaims() {}

    public static ClaimTable table() {
        return TABLE;
    }

    /** Network thread. */
    public static void onClaimItem(ServerPlayer player, ClaimItemPayload claim) {
        long now = System.nanoTime();
        if (!limiter(player, now).tryAcquire(now)) {
            return; // Not even an answer: hardly any honest client gets here, and its predictions time out.
        }
        if (!ServerConfig.FAST_ITEM_CLAIMS.get()) {
            reply(player, claim, ClaimStatus.DISABLED, 0);
            return;
        }
        ClaimTable.Decision decision = TABLE.claim(player.getUUID(), claim.entityId(), now);
        switch (decision.status()) {
            case GRANTED -> {
                boolean queued = false;
                try {
                    reply(player, claim, ClaimStatus.GRANTED, 0);
                    queued = queueCommit(player, claim);
                } finally {
                    if (!queued) {
                        TABLE.release(claim.entityId(), player.getUUID());
                    }
                }
            }
            // Answering from here could overtake the inventory update, which the server thread may still be sending.
            case COMMITTED -> queueCommit(player, claim);
            default -> reply(player, claim, decision.status(), decision.retryAfterMillis());
        }
    }

    /** Whether the item is off limits to everyone and everything except its holder. */
    public static boolean isReserved(ItemEntity item) {
        return holder(item) != null;
    }

    public static boolean isReservedForOther(ItemEntity item, UUID player) {
        UUID holder = holder(item);
        return holder != null && !holder.equals(player);
    }

    @Nullable
    private static UUID holder(ItemEntity item) {
        // In singleplayer the client's copy of the item has the same id.
        return item.level().isClientSide || item == handingOver ? null : TABLE.holder(item.getId());
    }

    /** Server thread. True while the holder is being given an item whose real-time delay is over. */
    public static boolean ignoresTickDelay(ItemEntity item) {
        return item == handingOver && isPickable(item);
    }

    private static ClaimLimiter limiter(ServerPlayer player, long now) {
        Attribute<ClaimLimiter> attribute = player.connection.getConnection().channel().attr(LIMITER);
        ClaimLimiter limiter = attribute.get();
        if (limiter == null) {
            ClaimLimiter created = new ClaimLimiter(now);
            ClaimLimiter existing = attribute.setIfAbsent(created);
            limiter = existing == null ? created : existing;
        }
        return limiter;
    }

    private static boolean queueCommit(ServerPlayer player, ClaimItemPayload claim) {
        try {
            player.server.executeIfPossible(() -> commit(player, claim));
            return true;
        } catch (RejectedExecutionException serverStopped) {
            return false;
        }
    }

    private static void commit(ServerPlayer player, ClaimItemPayload claim) {
        ClaimStatus result = ClaimStatus.REVOKED;
        MinecraftServer server = player.server;
        try {
            // A stopping server has already saved its players, so nothing may change hands any more. It also runs new
            // work on the calling thread.
            if (server.isSameThread() && !server.isStopped() && handOver(player, claim.entityId())) {
                result = ClaimStatus.COMMITTED;
            }
        } finally {
            if (result == ClaimStatus.REVOKED) {
                TABLE.refuse(claim.entityId(), player.getUUID(), System.nanoTime());
            }
            TABLE.release(claim.entityId(), player.getUUID());
            reply(player, claim, result, 0);
        }
    }

    /** Returns whether the player got the item, or as much of it as fits. */
    private static boolean handOver(ServerPlayer player, int entityId) {
        UUID id = player.getUUID();
        if (id.equals(TABLE.takenBy(entityId))) {
            sendInventory(player);
            return true;
        }
        if (!id.equals(TABLE.holder(entityId))
                || !(player.serverLevel().getEntity(entityId) instanceof ItemEntity item)
                || !item.isAlive()
                || !isPickable(item)
                || !canTouch(player, item)) {
            return false;
        }
        int count = item.getItem().getCount();
        handingOver = item;
        try {
            item.playerTouch(player);
        } finally {
            handingOver = null;
        }
        // Checked before the count, because vanilla puts the count back on a stack it has just emptied.
        if (!item.isRemoved() && item.getItem().getCount() >= count) {
            return false;
        }
        sendInventory(player);
        return true;
    }

    private static boolean isPickable(ItemEntity item) {
        PickupClock clock = (PickupClock) item;
        return !clock.networked$neverPickable() && clock.networked$pickableAtNanos() - System.nanoTime() <= 0;
    }

    /** The same box as in {@code Player.aiStep}, plus the tolerance. */
    private static boolean canTouch(ServerPlayer player, ItemEntity item) {
        if (!isPlaying(player) || !player.isAlive() || player.isSpectator()) {
            return false;
        }
        AABB box = player.getBoundingBox();
        Entity vehicle = player.getVehicle();
        box = vehicle != null && !vehicle.isRemoved()
                ? box.minmax(vehicle.getBoundingBox()).inflate(1.0, 0.0, 1.0)
                : box.inflate(1.0, 0.5, 1.0);
        return box.inflate(TOLERANCE + Math.max(Ships.lastStep(player), Ships.lastStep(item))).intersects(item.getBoundingBox());
    }

    /** False once the player has left or respawned, since both leave the old player object behind. */
    private static boolean isPlaying(ServerPlayer player) {
        return !player.hasDisconnected() && player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static void sendInventory(ServerPlayer player) {
        if (!isPlaying(player)) {
            return;
        }
        player.containerMenu.broadcastChanges();
        // Other screens leave out the off hand, and some leave out the inventory altogether. The client ignores menu 0
        // while another is open, and broadcasting it would make the server believe the client is up to date.
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (player.containerMenu.findSlot(inventory, slot).isEmpty()) {
                player.connection.send(new ClientboundContainerSetSlotPacket(
                        ClientboundContainerSetSlotPacket.PLAYER_INVENTORY, 0, slot, inventory.getItem(slot).copy()));
            }
        }
    }

    private static void reply(ServerPlayer player, ClaimItemPayload claim, ClaimStatus status, int retryAfterMillis) {
        if (player.connection.hasChannel(ClaimResultPayload.TYPE)) {
            PacketDistributor.sendToPlayer(player, new ClaimResultPayload(claim.claimId(), claim.entityId(), status, retryAfterMillis));
        }
    }

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Pre event) {
        Map<Integer, ClaimTable.Item> items = new HashMap<>();
        Map<UUID, ClaimTable.PlayerSpot> players = new HashMap<>();
        if (ServerConfig.FAST_ITEM_CLAIMS.get()) {
            collect(event.getServer(), items, players);
        }
        TABLE.publish(items, players, System.nanoTime());
    }

    /** Only items near a player, since no other can be claimed. */
    private static void collect(MinecraftServer server, Map<Integer, ClaimTable.Item> items, Map<UUID, ClaimTable.PlayerSpot> players) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isSpectator() || !player.connection.hasChannel(ClaimResultPayload.TYPE)) {
                continue;
            }
            Object dimension = player.level().dimension();
            Vec3 middle = player.getBoundingBox().getCenter();
            players.put(player.getUUID(), new ClaimTable.PlayerSpot(dimension, middle.x, middle.y, middle.z));
            AABB reach = player.getBoundingBox().inflate(ClaimTable.MAX_REACH);
            for (ItemEntity item : player.level().getEntitiesOfClass(ItemEntity.class, reach)) {
                PickupClock clock = (PickupClock) item;
                if (item.isAlive() && !clock.networked$neverPickable() && !items.containsKey(item.getId())) {
                    Vec3 at = item.getBoundingBox().getCenter();
                    items.put(item.getId(), new ClaimTable.Item(
                            item.getId(), dimension, at.x, at.y, at.z, clock.networked$pickableAtNanos(), item.getTarget()));
                }
            }
        }
    }

    @SubscribeEvent
    static void onPickedUp(ItemEntityPickupEvent.Post event) {
        if (event.getCurrentStack().isEmpty()) {
            TABLE.markTaken(event.getItemEntity().getId(), event.getPlayer().getUUID(), System.nanoTime());
        }
    }

    @SubscribeEvent
    static void onLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof ItemEntity item && !event.getLevel().isClientSide()) {
            TABLE.markGone(item.getId());
        }
    }

    @SubscribeEvent
    static void onServerStopped(ServerStoppedEvent event) {
        TABLE.clear();
    }
}
