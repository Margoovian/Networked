package dev.networked.client.claims;

import dev.networked.client.ClientConfig;
import dev.networked.client.claims.ClaimBook.Claim;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ItemPickupParticle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Claims dropped items and shows them as picked up early. Client main thread only. */
public final class PickupPredictions {
    /** Everything known about one player object in one level. Respawning or changing dimension starts a new one. */
    private static final class Session {
        final LocalPlayer player;
        final ClientLevel level;
        final ClaimBook book = new ClaimBook();
        final Overlay<ItemStack> overlay;
        boolean resync;
        /** Until then, the reply to an earlier resync may still be on its way. */
        long resyncUntil;
        /** The menu that resync asked for. The client ignores a reply for a menu it has closed since. */
        int resyncMenu;
        /** The server said it does not decide claims. */
        boolean disabled;

        Session(LocalPlayer player, ClientLevel level) {
            this.player = player;
            this.level = level;
            this.overlay = new Overlay<>(new InventorySlots(player.getInventory()));
        }
    }

    @Nullable
    private static Session session;

    private PickupPredictions() {}

    /** Items currently shown in the inventory that the server has not confirmed. */
    public static int predictedCount() {
        Session s = current();
        return s == null ? 0 : s.overlay.total();
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            session = null;
            return;
        }
        Session s = current();
        if (s == null) {
            s = session = new Session(minecraft.player, minecraft.level);
        }
        long now = Util.getMillis();
        s.overlay.trim();
        if (s.player.hasInfiniteMaterials()) {
            s.overlay.clear(); // Just switched to creative, whose inventory screen would make them real.
        }
        for (Claim claim : s.book.overdue(now)) {
            undo(s, claim, now, 0);
        }
        ClientLevel level = s.level;
        s.book.forgetGone(entityId -> level.getEntity(entityId) != null);
        if (s.resync || now < s.resyncUntil && s.player.containerMenu.containerId != s.resyncMenu) {
            s.resync = false;
            s.resyncMenu = s.player.containerMenu.containerId;
            s.resyncUntil = now + ClaimBook.ANSWER_TIMEOUT;
            requestInventory(s.player);
        }
        if (!ClientConfig.PREDICT_PICKUPS.get()) {
            s.disabled = false; // Switching prediction off and on asks the server again.
        } else if (!s.disabled && s.player.connection.hasChannel(ClaimItemPayload.TYPE)) {
            claimTouched(s, now);
        }
    }

    public static void onClaimResult(ClaimResultPayload payload) {
        Session s = current();
        Claim claim = s == null ? null : s.book.find(payload.claimId(), payload.entityId());
        if (claim == null) {
            return;
        }
        long now = Util.getMillis();
        switch (payload.status()) {
            case GRANTED -> {
                s.book.granted(claim, now);
                if (!claim.animated && !claim.taken && !s.book.revokedBefore(claim.entityId) && s.level.getEntity(claim.entityId) instanceof ItemEntity item) {
                    show(s, claim, item);
                }
            }
            case COMMITTED -> {
                s.overlay.remove(claim.id);
                s.book.committed(claim, now);
            }
            case DENIED -> undo(s, claim, now, 0);
            case REVOKED -> {
                undo(s, claim, now, 0);
                s.book.revoked(claim.entityId);
            }
            case DISABLED -> {
                undo(s, claim, now, 0);
                s.disabled = true;
            }
            case TOO_EARLY -> undo(s, claim, now, payload.retryAfterMillis());
        }
    }

    // The rest is called by mixins.

    public static boolean isHidden(Entity entity) {
        if (session == null || !(entity instanceof ItemEntity)) {
            return false;
        }
        Claim claim = session.book.byEntity(entity.getId());
        return claim != null && claim.hidden && entity.level() == session.level;
    }

    /** Whether we already played the animation and sound that vanilla is about to play. */
    public static boolean alreadyAnimated(ClientboundTakeItemEntityPacket packet) {
        Session s = current();
        Claim claim = s == null ? null : s.book.byEntity(packet.getItemId());
        return claim != null && claim.animated && packet.getPlayerId() == s.player.getId();
    }

    public static void onItemTaken(ClientboundTakeItemEntityPacket packet) {
        Session s = current();
        Claim claim = s == null ? null : s.book.byEntity(packet.getItemId());
        if (claim == null) {
            return;
        }
        if (packet.getPlayerId() == s.player.getId()) {
            claim.animated = false;
            claim.taken = true;
        } else {
            undo(s, claim, Util.getMillis(), 0);
        }
    }

    /**
     * Every server update of an inventory slot, from any menu or packet, ends up in {@link Inventory#setItem}. So do
     * local changes that replace a stack, which end a prediction just the same.
     */
    public static void onSlotReplaced(Inventory inventory, int slot) {
        // Also called for server players, on the server thread.
        if (inventory.player instanceof LocalPlayer && session != null && session.player == inventory.player) {
            session.overlay.forget(slot);
        }
    }

    public static void aroundClick(Runnable click) {
        Session s = current();
        if (s == null) {
            click.run();
        } else if (s.overlay.click(click)) {
            s.resync = true;
        }
    }

    /**
     * The server assumes the client already knows the result of its own drop and does not send the slot. If a pickup's
     * slot update (or an earlier resync) was on its way, it would then overwrite the drop with one item too many.
     */
    public static void onDrop() {
        Session s = current();
        if (s != null && (!s.book.isEmpty() || Util.getMillis() < s.resyncUntil)) {
            s.resync = true;
        }
    }

    @Nullable
    private static Session current() {
        Minecraft minecraft = Minecraft.getInstance();
        Session s = session;
        return s != null && s.player == minecraft.player && s.level == minecraft.level ? s : null;
    }

    private static void claimTouched(Session s, long now) {
        LocalPlayer player = s.player;
        if (player.getHealth() <= 0.0F || player.isSpectator()) {
            return;
        }
        for (ItemEntity item : s.level.getEntitiesOfClass(ItemEntity.class, pickupBox(player))) {
            // Subclasses may have their own pickup rules.
            if (item.getClass() != ItemEntity.class || item.isRemoved() || item.getItem().isEmpty()
                    || !s.book.mayClaim(item.getId(), now) || !s.overlay.fits(item.getItem())) {
                continue;
            }
            Claim claim = s.book.open(item.getId(), now);
            PacketDistributor.sendToServer(new ClaimItemPayload(claim.id, claim.entityId));
            if (ClaimBook.predictAtOnce(item.tickCount, nearestRival(s, item), s.book.failedBefore(claim.entityId))) {
                show(s, claim, item);
            }
        }
    }

    /** Same as in {@link Player#aiStep}. */
    private static AABB pickupBox(Player player) {
        Entity vehicle = player.getVehicle();
        return vehicle != null && !vehicle.isRemoved()
                ? player.getBoundingBox().minmax(vehicle.getBoundingBox()).inflate(1.0, 0.0, 1.0)
                : player.getBoundingBox().inflate(1.0, 0.5, 1.0);
    }

    private static double nearestRival(Session s, ItemEntity item) {
        return s.level.players().stream()
                .filter(other -> other != s.player && !other.isSpectator())
                .mapToDouble(other -> other.distanceTo(item))
                .min().orElse(Double.MAX_VALUE);
    }

    private static void show(Session s, Claim claim, ItemEntity item) {
        ItemStack stack = item.getItem();
        // The creative inventory screen sends its slots to the server, which would make predicted items real.
        int shown = s.player.hasInfiniteMaterials() ? stack.getCount() : s.overlay.add(claim.id, stack.copy(), stack.getCount());
        if (shown == 0) {
            return;
        }
        claim.animated = true;
        claim.hidden = shown == stack.getCount();
        // As in ClientPacketListener.handleTakeItemEntity.
        Minecraft minecraft = Minecraft.getInstance();
        float pitch = (s.level.random.nextFloat() - s.level.random.nextFloat()) * 1.4F + 2.0F;
        s.level.playLocalSound(item.getX(), item.getY(), item.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.2F, pitch, false);
        minecraft.particleEngine.add(new ItemPickupParticle(minecraft.getEntityRenderDispatcher(), minecraft.renderBuffers(), s.level, item, s.player));
    }

    private static void undo(Session s, Claim claim, long now, int retryAfter) {
        if (s.overlay.remove(claim.id)) {
            s.resync = true;
        }
        s.book.failed(claim, now, retryAfter);
    }

    /**
     * A click on nothing with an impossible state id makes the server send the whole open menu. It handles this after
     * everything we sent before, so the reply is up to date.
     */
    private static void requestInventory(LocalPlayer player) {
        if (!player.hasInfiniteMaterials()) {
            player.connection.send(new ServerboundContainerClickPacket(player.containerMenu.containerId, -1, -1, 0, ClickType.PICKUP,
                    player.containerMenu.getCarried().copy(), Int2ObjectMaps.emptyMap()));
        }
    }
}
