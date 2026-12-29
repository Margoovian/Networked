package dev.networked.selftest;

import dev.networked.client.ClientConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Watches one item at a time through one player's eyes, checking just before each frame is drawn. Runs in both games.
 * It only looks at the inventory and the world, so it measures the same way with and without Networked.
 */
public final class RaceView {
    /** Longer than a slow tick plus the ping, so an answer that is still on its way is not missed. */
    private static final int SETTLE_MICROS = 400_000;

    /** Still lying there this long after we touched it: the server refuses to hand it over. */
    private static final int REFUSED_MICROS = 2_000_000;

    /** How long an item lies nearby before the player steps to it. */
    private static final int LYING_TICKS = 45;

    private static final double WALK_RANGE = 4;
    private static final double STEP = 1.5;

    private enum State { WAITING, HAS_ITEM, GONE }

    private ItemEntity item;
    private boolean watching;
    private int stepAtAge;

    private State state;
    private long touchedAt;
    private long shownAt;
    private long changedAt;
    private int takenBack;
    private int mostSeen;

    /** Each new item starts a new round. */
    @SubscribeEvent
    public void onJoin(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() || !(event.getEntity() instanceof ItemEntity joined)) {
            return;
        }

        boolean sameItem = this.item != null && this.item.getId() == joined.getId();
        this.item = joined;

        if (!sameItem) {
            this.startWatching();
        }
    }

    private void startWatching() {
        this.watching = true;
        // The random part spreads the steps over the server's tick.
        this.stepAtAge = LYING_TICKS + ThreadLocalRandom.current().nextInt(5);

        this.state = State.WAITING;
        this.touchedAt = 0;
        this.shownAt = 0;
        this.changedAt = RaceProcess.now();
        this.takenBack = 0;
        this.mostSeen = 0;

        this.checkTouch();
    }

    /** Steps to an item that has been lying nearby for a while. Items dropped within reach need no step. */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        if (!this.watching) {
            ClientConfig.PREDICT_PICKUPS.set(!Files.exists(RaceProcess.VANILLA_ROUND));
            return;
        }

        LocalPlayer player = Minecraft.getInstance().player;

        if (player == null) {
            return;
        }

        boolean timeToStep = this.touchedAt == 0 && this.item.tickCount == this.stepAtAge;

        if (timeToStep && player.distanceTo(this.item) < WALK_RANGE) {
            player.setPos(player.getX() + STEP, player.getY(), player.getZ());
        }
    }

    @SubscribeEvent
    public void onFrame(TickEvent.RenderTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (!this.watching || minecraft.player == null || minecraft.level == null) {
            return;
        }

        if (!this.item.isRemoved()) {
            this.checkTouch();
        }

        int count = count(minecraft.player.getInventory());
        this.mostSeen = Math.max(this.mostSeen, count);

        Entity itemInWorld = minecraft.level.getEntity(this.item.getId());
        State seen = stateFor(count, itemInWorld);
        long now = RaceProcess.now();

        if (seen != this.state) {
            this.changeState(seen, now);
        }

        boolean settled = seen != State.WAITING && now - this.changedAt > SETTLE_MICROS;

        if (settled || this.isRefused(now)) {
            this.watching = false;
            RaceReport report = new RaceReport(this.touchedAt, this.shownAt, this.changedAt, this.takenBack, this.mostSeen, count);
            report.send(minecraft.getUser().getName(), this.item.getId());
        }
    }

    private static State stateFor(int count, Entity itemInWorld) {
        if (count > 0) {
            return State.HAS_ITEM;
        }

        boolean visible = itemInWorld != null && !itemInWorld.isInvisible();
        return visible ? State.WAITING : State.GONE;
    }

    private void changeState(State seen, long now) {
        if (this.state == State.HAS_ITEM) {
            this.takenBack++;
        }

        if (seen == State.HAS_ITEM && this.shownAt == 0) {
            this.shownAt = now;
        }

        this.state = seen;
        this.changedAt = now;
    }

    private boolean isRefused(long now) {
        long unchangedSince = Math.max(this.changedAt, this.touchedAt);
        return this.touchedAt != 0 && now - unchangedSince > REFUSED_MICROS;
    }

    /** The same box in which Player.aiStep looks for things to pick up. */
    private void checkTouch() {
        LocalPlayer player = Minecraft.getInstance().player;

        if (this.touchedAt != 0 || player == null) {
            return;
        }

        AABB reach = player.getBoundingBox().inflate(1.0, 0.5, 1.0);

        if (reach.intersects(this.item.getBoundingBox())) {
            this.touchedAt = RaceProcess.now();
        }
    }

    static int count(Inventory inventory) {
        int count = 0;

        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            count += inventory.getItem(slot).getCount();
        }

        return count;
    }
}
