package dev.networked.client.claims;

import dev.networked.client.ClientConfig;
import dev.networked.client.claims.ClaimBook.Claim;
import dev.networked.common.protocol.ClaimItemPayload;
import dev.networked.common.protocol.ClaimResultPayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ItemPickupParticle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jetbrains.annotations.Nullable;

/** Claims dropped items and shows them as picked up early. Client main thread only. */
public final class PickupPredictions {
    /** The server named no time to wait, so back off for longer after every failure. */
    private static final int NO_RETRY_TIME = 0;

    private static final int IMPOSSIBLE_STATE_ID = -1;
    private static final short NO_SLOT = -1;
    private static final byte LEFT_BUTTON = 0;

    /**
     * May still belong to an earlier player or level until the next client tick. Use {@link #currentSession()} unless
     * the caller checks what it needs itself.
     */
    @Nullable
    private static Session storedSession;

    /** Everything known about one player object in one level. Respawning or changing dimension starts a new one. */
    private static final class Session {
        final LocalPlayer player;
        final ClientLevel level;

        final ClaimBook book = new ClaimBook();
        final Overlay<ItemStack> overlay;

        /** The server should send the open menu again, because we may show something wrong. */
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

    private PickupPredictions() {}

    /** Items currently shown in the inventory that the server has not confirmed. */
    public static int predictedCount() {
        Session session = currentSession();
        return session == null ? 0 : session.overlay.total();
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null || minecraft.level == null) {
            storedSession = null;
            return;
        }

        Session session = currentOrNewSession(minecraft.player, minecraft.level);
        long now = Util.getMillis();

        session.overlay.trim();
        clearPredictionsInCreative(session);
        undoOverdueClaims(session, now);
        forgetGoneItems(session);
        resyncIfNeeded(session, now);
        claimTouchedItemsIfEnabled(session, now);
    }

    public static void onClaimResult(ClaimResultPayload payload) {
        Session session = currentSession();

        if (session == null) {
            return;
        }

        Claim claim = session.book.find(payload.claimId(), payload.entityId());

        if (claim == null) {
            return;
        }

        long now = Util.getMillis();

        switch (payload.status()) {
            case GRANTED -> {
                session.book.granted(claim, now);
                showGrantedItem(session, claim);
            }
            case COMMITTED -> {
                session.overlay.remove(claim.id);
                session.book.committed(claim, now);
            }
            case DENIED -> undo(session, claim, now, NO_RETRY_TIME);
            case REVOKED -> {
                undo(session, claim, now, NO_RETRY_TIME);
                session.book.revoked(claim.entityId);
            }
            case DISABLED -> {
                undo(session, claim, now, NO_RETRY_TIME);
                session.disabled = true;
            }
            case TOO_EARLY -> undo(session, claim, now, payload.retryAfterMillis());
        }
    }

    // The remaining public methods are called by mixins.

    public static boolean isHidden(Entity entity) {
        Session session = storedSession;

        if (session == null || !(entity instanceof ItemEntity)) {
            return false;
        }

        Claim claim = session.book.byEntity(entity.getId());
        return claim != null && claim.hidden && entity.level() == session.level;
    }

    /** Whether we already played the animation and sound that vanilla is about to play. */
    public static boolean alreadyAnimated(ClientboundTakeItemEntityPacket packet) {
        Session session = currentSession();

        if (session == null) {
            return false;
        }

        Claim claim = session.book.byEntity(packet.getItemId());
        return claim != null && claim.animated && packet.getPlayerId() == session.player.getId();
    }

    public static void onItemTaken(ClientboundTakeItemEntityPacket packet) {
        Session session = currentSession();

        if (session == null) {
            return;
        }

        Claim claim = session.book.byEntity(packet.getItemId());

        if (claim == null) {
            return;
        }

        boolean takenByUs = packet.getPlayerId() == session.player.getId();

        if (takenByUs) {
            claim.animated = false;
            claim.taken = true;
        } else {
            undo(session, claim, Util.getMillis(), NO_RETRY_TIME);
        }
    }

    /**
     * Every server update of an inventory slot, from any menu or packet, ends up in {@link Inventory#setItem}. So do
     * local changes that replace a stack, which end a prediction just the same.
     */
    public static void onSlotReplaced(Inventory inventory, int slot) {
        // Also called for server players, on the server thread. Those must not get as far as the session.
        if (!(inventory.player instanceof LocalPlayer)) {
            return;
        }

        Session session = storedSession;

        if (session != null && session.player == inventory.player) {
            session.overlay.forget(slot);
        }
    }

    public static void aroundClick(Runnable click) {
        Session session = currentSession();

        if (session == null) {
            click.run();
            return;
        }

        boolean changedPredictedSlot = session.overlay.click(click);

        if (changedPredictedSlot) {
            session.resync = true;
        }
    }

    /**
     * The server assumes the client already knows the result of its own drop and does not send the slot. If a pickup's
     * slot update (or an earlier resync) was on its way, it would then overwrite the drop with one item too many.
     */
    public static void onDrop() {
        Session session = currentSession();

        if (session != null && slotUpdateMayBeUnderWay(session)) {
            session.resync = true;
        }
    }

    private static boolean slotUpdateMayBeUnderWay(Session session) {
        return !session.book.isEmpty() || Util.getMillis() < session.resyncUntil;
    }

    /** The stored session, or null if the player or level has changed since it was made. */
    @Nullable
    private static Session currentSession() {
        Minecraft minecraft = Minecraft.getInstance();
        Session session = storedSession;

        if (session == null) {
            return null;
        }

        boolean isCurrent = session.player == minecraft.player && session.level == minecraft.level;
        return isCurrent ? session : null;
    }

    private static Session currentOrNewSession(LocalPlayer player, ClientLevel level) {
        Session session = currentSession();

        if (session == null) {
            session = new Session(player, level);
            storedSession = session;
        }

        return session;
    }

    /** For a player who just switched to creative, whose inventory screen would make predicted items real. */
    private static void clearPredictionsInCreative(Session session) {
        if (session.player.hasInfiniteMaterials()) {
            session.overlay.clear();
        }
    }

    private static void undoOverdueClaims(Session session, long now) {
        for (Claim claim : session.book.overdue(now)) {
            undo(session, claim, now, NO_RETRY_TIME);
        }
    }

    private static void forgetGoneItems(Session session) {
        ClientLevel level = session.level;
        session.book.forgetGone(entityId -> level.getEntity(entityId) != null);
    }

    private static void resyncIfNeeded(Session session, long now) {
        int openMenu = session.player.containerMenu.containerId;
        boolean replyWouldBeIgnored = now < session.resyncUntil && openMenu != session.resyncMenu;

        if (session.resync || replyWouldBeIgnored) {
            session.resync = false;
            session.resyncMenu = openMenu;
            session.resyncUntil = now + ClaimBook.ANSWER_TIMEOUT;
            requestInventory(session.player);
        }
    }

    /**
     * A click on nothing with an impossible state id makes the server send the whole open menu. It handles this after
     * everything we sent before, so the reply is up to date.
     */
    private static void requestInventory(LocalPlayer player) {
        if (player.hasInfiniteMaterials()) {
            return;
        }

        AbstractContainerMenu menu = player.containerMenu;
        HashedStack carried = HashedStack.create(menu.getCarried(), player.connection.decoratedHashOpsGenenerator());

        player.connection.send(new ServerboundContainerClickPacket(
                menu.containerId,
                IMPOSSIBLE_STATE_ID,
                NO_SLOT,
                LEFT_BUTTON,
                ContainerInput.PICKUP,
                Int2ObjectMaps.emptyMap(),
                carried));
    }

    private static void claimTouchedItemsIfEnabled(Session session, long now) {
        if (!ClientConfig.PREDICT_PICKUPS.get()) {
            // Switching prediction off and on asks the server again.
            session.disabled = false;
            return;
        }

        if (!session.disabled && session.player.connection.hasChannel(ClaimItemPayload.TYPE)) {
            claimTouchedItems(session, now);
        }
    }

    private static void claimTouchedItems(Session session, long now) {
        LocalPlayer player = session.player;

        if (player.getHealth() <= 0.0F || player.isSpectator()) {
            return;
        }

        for (ItemEntity item : session.level.getEntitiesOfClass(ItemEntity.class, pickupBox(player))) {
            if (mayClaim(session, item, now)) {
                claim(session, item, now);
            }
        }
    }

    /** Same as in {@link Player#aiStep}. */
    private static AABB pickupBox(Player player) {
        Entity vehicle = player.getVehicle();

        if (vehicle != null && !vehicle.isRemoved()) {
            return player.getBoundingBox().minmax(vehicle.getBoundingBox()).inflate(1.0, 0.0, 1.0);
        }

        return player.getBoundingBox().inflate(1.0, 0.5, 1.0);
    }

    private static boolean mayClaim(Session session, ItemEntity item, long now) {
        // Subclasses may have their own pickup rules.
        boolean isPlainItem = item.getClass() == ItemEntity.class;

        if (!isPlainItem || item.isRemoved() || item.getItem().isEmpty()) {
            return false;
        }

        return session.book.mayClaim(item.getId(), now) && session.overlay.fits(item.getItem());
    }

    private static void claim(Session session, ItemEntity item, long now) {
        Claim claim = session.book.open(item.getId(), now);
        ClientPacketDistributor.sendToServer(new ClaimItemPayload(claim.id, claim.entityId));

        double rivalDistance = nearestRivalDistance(session, item);
        boolean failedBefore = session.book.failedBefore(claim.entityId);

        if (ClaimBook.predictAtOnce(item.tickCount, rivalDistance, failedBefore)) {
            show(session, claim, item);
        }
    }

    private static double nearestRivalDistance(Session session, ItemEntity item) {
        return session.level.players().stream()
                .filter(other -> other != session.player && !other.isSpectator())
                .mapToDouble(other -> other.distanceTo(item))
                .min()
                .orElse(Double.MAX_VALUE);
    }

    /** Shows an item we did not dare to predict, now that the server said it is ours. */
    private static void showGrantedItem(Session session, Claim claim) {
        boolean alreadyPlayed = claim.animated || claim.taken;

        if (alreadyPlayed || session.book.revokedBefore(claim.entityId)) {
            return;
        }

        if (session.level.getEntity(claim.entityId) instanceof ItemEntity item) {
            show(session, claim, item);
        }
    }

    private static void show(Session session, Claim claim, ItemEntity item) {
        ItemStack stack = item.getItem();
        int shown = addToInventory(session, claim, stack);

        if (shown == 0) {
            return;
        }

        claim.animated = true;
        claim.hidden = shown == stack.getCount();
        playPickupEffects(session, item);
    }

    /** Returns how many items to show as picked up. */
    private static int addToInventory(Session session, Claim claim, ItemStack stack) {
        // The creative inventory screen sends its slots to the server, which would make predicted items real.
        if (session.player.hasInfiniteMaterials()) {
            return stack.getCount();
        }

        return session.overlay.add(claim.id, stack.copy(), stack.getCount());
    }

    /** As in ClientPacketListener.handleTakeItemEntity. */
    private static void playPickupEffects(Session session, ItemEntity item) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = session.level;

        float volume = 0.2F;
        float pitch = (level.getRandom().nextFloat() - level.getRandom().nextFloat()) * 1.4F + 2.0F;
        level.playLocalSound(item.getX(), item.getY(), item.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, volume, pitch, false);

        EntityRenderState picture = minecraft.getEntityRenderDispatcher().extractEntity(item, 1.0F);
        minecraft.particleEngine.add(new ItemPickupParticle(level, picture, session.player, item.getDeltaMovement()));
    }

    private static void undo(Session session, Claim claim, long now, int retryAfter) {
        boolean usedPredictedItems = session.overlay.remove(claim.id);

        if (usedPredictedItems) {
            session.resync = true;
        }

        session.book.failed(claim, now, retryAfter);
    }
}
