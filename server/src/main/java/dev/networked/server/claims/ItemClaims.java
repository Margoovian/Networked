package dev.networked.server.claims;

import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.RateLimiter;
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
import net.minecraft.world.item.ItemStack;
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
    /** In blocks. Items slide and players move between what the client saw and what the server sees. */
    private static final double TOLERANCE = 0.5;

    /** Enough to walk into the contents of several broken chests. */
    private static final int CLAIMS_AT_ONCE = 256;

    private static final int CLAIMS_PER_SECOND = 100;

    private static final AttributeKey<RateLimiter> LIMITER = AttributeKey.valueOf("networked:claim_limiter");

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
        long nowNanos = System.nanoTime();

        if (!limiter(player, nowNanos).tryAcquire(nowNanos)) {
            // Not even an answer: hardly any honest client gets here, and its predictions time out.
            return;
        }

        if (!ServerConfig.FAST_ITEM_CLAIMS.get()) {
            reply(player, claim, ClaimStatus.DISABLED, 0);
            return;
        }

        ClaimTable.Decision decision = TABLE.claim(player.getUUID(), claim.entityId(), nowNanos);

        switch (decision.status()) {
            case GRANTED -> grant(player, claim);
            // Answering from here could overtake the inventory update, which the server thread may still be sending.
            case COMMITTED -> queueCommit(player, claim);
            default -> reply(player, claim, decision.status(), decision.retryAfterMillis());
        }
    }

    /** Network thread. Answers at once and leaves the hand-over to the server thread, or lets go if that is impossible. */
    private static void grant(ServerPlayer player, ClaimItemPayload claim) {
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
        if (item.level().isClientSide || item == handingOver) {
            return null;
        }

        return TABLE.holder(item.getId());
    }

    /** Server thread. True while the holder is being given an item whose real-time delay is over. */
    public static boolean ignoresTickDelay(ItemEntity item) {
        return item == handingOver && isPickable(item);
    }

    private static RateLimiter limiter(ServerPlayer player, long nowNanos) {
        Attribute<RateLimiter> attribute = player.connection.getConnection().channel().attr(LIMITER);
        RateLimiter limiter = attribute.get();

        if (limiter != null) {
            return limiter;
        }

        RateLimiter created = new RateLimiter(CLAIMS_AT_ONCE, CLAIMS_PER_SECOND, nowNanos);
        RateLimiter existing = attribute.setIfAbsent(created);

        return existing == null ? created : existing;
    }

    /** Returns false if the server has stopped and will not run the commit. */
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
            boolean mayChangeHands = server.isSameThread() && !server.isStopped();

            if (mayChangeHands && handOver(player, claim.entityId())) {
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
        UUID playerId = player.getUUID();

        if (playerId.equals(TABLE.takenBy(entityId))) {
            sendInventory(player);
            return true;
        }

        if (!playerId.equals(TABLE.holder(entityId))) {
            return false;
        }

        Entity entity = player.serverLevel().getEntity(entityId);

        if (!(entity instanceof ItemEntity item)) {
            return false;
        }

        boolean canPickUp = item.isAlive() && isPickable(item) && canTouch(player, item);

        if (!canPickUp || !pickUp(player, item)) {
            return false;
        }

        sendInventory(player);
        return true;
    }

    /** Runs vanilla's pickup with the reservation out of the way. Returns whether the player got any of the item. */
    private static boolean pickUp(ServerPlayer player, ItemEntity item) {
        int countBefore = item.getItem().getCount();

        handingOver = item;

        try {
            item.playerTouch(player);
        } finally {
            handingOver = null;
        }

        // Removal is checked before the count, because vanilla puts the count back on a stack it has just emptied.
        return item.isRemoved() || item.getItem().getCount() < countBefore;
    }

    private static boolean isPickable(ItemEntity item) {
        PickupClock clock = (PickupClock) item;

        return !clock.networked$neverPickable() && clock.networked$pickableAtNanos() - System.nanoTime() <= 0;
    }

    /** Vanilla's pickup box, plus the tolerance and however far a moving ship has just carried either of them. */
    private static boolean canTouch(ServerPlayer player, ItemEntity item) {
        if (!isPlaying(player) || !player.isAlive() || player.isSpectator()) {
            return false;
        }

        AABB pickupBox = vanillaPickupBox(player);
        double shipMovement = Math.max(Ships.lastStep(player), Ships.lastStep(item));
        AABB reach = pickupBox.inflate(TOLERANCE + shipMovement);

        return reach.intersects(item.getBoundingBox());
    }

    /** The same box as in {@code Player.aiStep}. */
    private static AABB vanillaPickupBox(ServerPlayer player) {
        AABB playerBox = player.getBoundingBox();
        Entity vehicle = player.getVehicle();

        if (vehicle != null && !vehicle.isRemoved()) {
            return playerBox.minmax(vehicle.getBoundingBox()).inflate(1.0, 0.0, 1.0);
        }

        return playerBox.inflate(1.0, 0.5, 1.0);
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
            boolean missingFromMenu = player.containerMenu.findSlot(inventory, slot).isEmpty();

            if (missingFromMenu) {
                sendInventorySlot(player, slot, inventory.getItem(slot).copy());
            }
        }
    }

    private static void sendInventorySlot(ServerPlayer player, int slot, ItemStack stack) {
        int containerId = ClientboundContainerSetSlotPacket.PLAYER_INVENTORY;
        int stateId = 0;

        player.connection.send(new ClientboundContainerSetSlotPacket(containerId, stateId, slot, stack));
    }

    /** Does nothing for players without the mod. */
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
            boolean canClaim = player.isAlive() && !player.isSpectator() && player.connection.hasChannel(ClaimResultPayload.TYPE);

            if (canClaim) {
                Object dimension = player.level().dimension();
                Vec3 middle = player.getBoundingBox().getCenter();

                players.put(player.getUUID(), new ClaimTable.PlayerSpot(dimension, middle.x, middle.y, middle.z));
                collectItemsNear(player, dimension, items);
            }
        }
    }

    private static void collectItemsNear(ServerPlayer player, Object dimension, Map<Integer, ClaimTable.Item> items) {
        AABB reach = player.getBoundingBox().inflate(ClaimTable.MAX_REACH);

        for (ItemEntity item : player.level().getEntitiesOfClass(ItemEntity.class, reach)) {
            PickupClock clock = (PickupClock) item;
            boolean isNewCandidate = item.isAlive() && !clock.networked$neverPickable() && !items.containsKey(item.getId());

            if (isNewCandidate) {
                items.put(item.getId(), describe(item, dimension, clock.networked$pickableAtNanos()));
            }
        }
    }

    private static ClaimTable.Item describe(ItemEntity item, Object dimension, long pickableAtNanos) {
        Vec3 middle = item.getBoundingBox().getCenter();

        return new ClaimTable.Item(item.getId(), dimension, middle.x, middle.y, middle.z, pickableAtNanos, item.getTarget());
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
