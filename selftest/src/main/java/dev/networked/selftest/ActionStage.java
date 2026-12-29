package dev.networked.selftest;

import dev.networked.server.dev.LagSimulator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The server's half of the {@link ActionTest}, in singleplayer or on a dedicated server. */
final class ActionStage {
    /** The height to stand at. A normal world needs a platform in the sky. */
    static final int Y = Integer.getInteger("networked.stage.y", -60);
    static final BlockPos CHEST = new BlockPos(2, Y, 0);
    static final BlockPos LEVER = new BlockPos(2, Y, 2);
    static final BlockPos FLOOR = new BlockPos(-2, Y - 1, -3);
    static final List<BlockPos> DIRT = List.of(new BlockPos(-1, Y, 3), new BlockPos(0, Y, 3), new BlockPos(1, Y, 3));
    static final int PLACES = 7;
    static final int APPLE_SLOT = 0;
    static final int SWORD_SLOT = 1;
    static final int BOW_SLOT = 2;
    static final int DIRT_SLOT = 3;
    static final int PEARL_SLOT = 4;
    static final int EMPTY_SLOT = 8;

    private static ActionStage stage;

    private ServerPlayer player;
    private long cooldownStarted;
    private int playerTicks;
    private int serverTicks;
    private long countingSince;

    static ActionStage get() {
        if (stage == null) {
            stage = new ActionStage();
        }
        return stage;
    }

    void onRequest(ServerPlayer sender, StageRequest request) {
        this.player = sender;
        ServerLevel level = sender.serverLevel();
        switch (request.kind()) {
            case StageRequest.PREPARE -> {
                LagSimulator.setTickLag(request.value(), request.flag());
                this.prepare(level.getServer().overworld(), sender, request.value() > 0);
            }
            case StageRequest.USE_NETWORKED -> ServerSettings.setAll(request.flag());
            case StageRequest.GIVE_EFFECT -> sender.addEffect(new MobEffectInstance(MobEffects.GLOWING, 40));
            case StageRequest.DROP_ITEM -> {
                ItemEntity item = new ItemEntity(level, sender.getX(), sender.getY() + 0.1, sender.getZ(), new ItemStack(Items.DIAMOND), 0, 0, 0);
                item.setNoPickUpDelay();
                level.addFreshEntity(item);
            }
            case StageRequest.COUNT_TICKS -> {
                double seconds = (Clock.now() - this.countingSince) / 1e6;
                this.report(StageReport.PLAYER_TICKS_PER_SECOND, this.playerTicks / seconds);
                this.report(StageReport.SERVER_TPS, this.serverTicks / seconds);
            }
            default -> {}
        }
    }

    private void report(int kind, double value) {
        PacketDistributor.sendToPlayer(this.player, new StageReport(kind, value));
    }

    private void prepare(ServerLevel level, ServerPlayer player, boolean slowMobs) {
        level.setDayTime(6_000);
        AABB area = new AABB(-20, Y - 8, -20, 30, Y + 20, 30);
        level.getEntitiesOfClass(Entity.class, area, entity -> !(entity instanceof Player)).forEach(Entity::discard);
        for (BlockPos pos : BlockPos.betweenClosed(-8, Y - 1, -8, 20, Y - 1, 20)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(-8, Y, -8, 20, Y + 3, 20)) {
            if (!level.getBlockState(pos).isAir() && !level.getBlockState(pos).is(Blocks.CHEST)) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
        }
        level.setBlockAndUpdate(CHEST, Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(LEVER, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
        DIRT.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState()));
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.setItem(APPLE_SLOT, new ItemStack(Items.GOLDEN_APPLE, 8));
        inventory.setItem(SWORD_SLOT, new ItemStack(Items.IRON_SWORD));
        inventory.setItem(BOW_SLOT, new ItemStack(Items.BOW));
        inventory.setItem(DIRT_SLOT, new ItemStack(Items.DIRT, 32));
        inventory.setItem(PEARL_SLOT, new ItemStack(Items.ENDER_PEARL, 16));
        inventory.setItem(9, new ItemStack(Items.ARROW, 64));
        player.removeAllEffects();
        player.setInvulnerable(true); // Monsters of a normal world must not get in the way.
        player.teleportTo(level, 0.5, Y, 0.5, 0, -30);
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setNoAi(true);
        pig.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1_000);
        pig.setHealth(1_000);
        pig.setPos(0.5, Y, -1.5);
        level.addFreshEntity(pig);
        // These carry the lag when it is spread.
        for (int i = 0; i < (slowMobs ? 60 : 0); i++) {
            Entity stand = EntityType.ARMOR_STAND.create(level);
            stand.setPos(10.5 + i % 10, Y, 10.5 + i / 10);
            level.addFreshEntity(stand);
        }
        this.cooldownStarted = 0;
        this.playerTicks = 0;
        this.serverTicks = 0;
        this.countingSince = Clock.now();
        this.report(StageReport.READY, pig.getId());
    }

    @SubscribeEvent
    void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() == this.player && this.player != null) {
            this.report(StageReport.PLACED_AT, Clock.now());
        }
    }

    @SubscribeEvent
    void onJoin(EntityJoinLevelEvent event) {
        if (this.player != null && event.getEntity() instanceof AbstractArrow arrow && arrow.getOwner() == this.player) {
            this.report(StageReport.ARROW_SPEED, arrow.getDeltaMovement().length());
        }
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) {
        this.serverTicks++;
    }

    /** What another mod would use for its own cooldowns. */
    @SubscribeEvent
    void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() != this.player) {
            return;
        }
        this.playerTicks++;
        boolean cooling = this.player.getCooldowns().isOnCooldown(Items.ENDER_PEARL);
        if (cooling && this.cooldownStarted == 0) {
            this.cooldownStarted = Clock.now();
        } else if (!cooling && this.cooldownStarted != 0) {
            this.report(StageReport.COOLDOWN_MILLIS, (Clock.now() - this.cooldownStarted) / 1_000.0);
            this.cooldownStarted = 0;
        }
    }
}
