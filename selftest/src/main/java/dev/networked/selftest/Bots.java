package dev.networked.selftest;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Cost;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Simulated players for a dedicated server, controlled with {@code /bots <count>}. They live in different places, so each
 * keeps its own chunks and mobs running, and they dig, build, throw and pick up things like a real client would. Every
 * fourth one explores new land.
 */
final class Bots {
    private static final int APART = 320;
    private static final int DIRT_EACH = 64;

    private record Bot(MockClient client, BlockPos home, int offset, boolean explorer, Times times) {
        BlockPos dirt() {
            return this.home.offset(2, 0, 0);
        }
    }

    /** When a bot last asked for something, and how long the server took each time, in microseconds. */
    private static final class Times {
        /** Only the bot itself knows this, like a real client. The server learns of it later when it is slow. */
        double travelled;
        volatile long askedToPlace;
        volatile long askedToBreak;
        final List<Long> placing = new ArrayList<>();
        final List<Long> breaking = new ArrayList<>();
    }

    private final List<Bot> bots = new ArrayList<>();
    private volatile boolean exploring = true;
    private long reportedAt = Clock.now();
    private long lastTick;
    private long worstTick;
    private int ticks;
    private final List<Mob> mobs = new ArrayList<>();
    private volatile List<Bot> active = List.of();

    Bots() {
        Thread thread = new Thread(this::play, "Bots");
        thread.setDaemon(true);
        thread.start();
    }

    @SubscribeEvent
    void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("bots").requires(source -> source.hasPermission(4))
                .then(Commands.argument("count", IntegerArgumentType.integer(0, 40)).executes(context -> {
                    this.setCount(context.getSource().getServer(), IntegerArgumentType.getInteger(context, "count"));
                    context.getSource().sendSuccess(() -> Component.literal(this.bots.size() + " bots"), false);
                    return this.bots.size();
                }))
                .then(Commands.literal("mobs").then(Commands.argument("each", IntegerArgumentType.integer(0, 1_000)).executes(context -> {
                    this.setMobs(context.getSource().getServer().overworld(), IntegerArgumentType.getInteger(context, "each"));
                    return 1;
                })))
                .then(Commands.literal("networked").then(Commands.argument("on", BoolArgumentType.bool()).executes(context -> {
                    ServerSettings.setAll(BoolArgumentType.getBool(context, "on"));
                    return 1;
                })))
                .then(Commands.literal("only").then(Commands.argument("feature", StringArgumentType.word()).executes(context -> {
                    // For finding out what each part costs.
                    String feature = StringArgumentType.getString(context, "feature");
                    ServerSettings.setAll(false);
                    ServerConfig.PLAYER_LANE.set(feature.startsWith("lane"));
                    ServerConfig.REAL_TIME_PLAYERS.set(feature.endsWith("players"));
                    return 1;
                })))
                .then(Commands.literal("explore").then(Commands.argument("on", BoolArgumentType.bool()).executes(context -> {
                    this.exploring = BoolArgumentType.getBool(context, "on");
                    return 1;
                })))
                .then(Commands.literal("report").executes(context -> {
                    String report = this.report(context.getSource().getLevel());
                    context.getSource().sendSuccess(() -> Component.literal(report), false);
                    return 1;
                })));
    }

    /** Everything since the last report. */
    private String report(ServerLevel level) {
        double seconds = (Clock.now() - this.reportedAt) / 1e6;
        List<Long> placing = new ArrayList<>();
        List<Long> breaking = new ArrayList<>();
        int dirt = 0;
        int sentBack = 0;
        for (Bot bot : this.bots) {
            placing.addAll(bot.times().placing);
            breaking.addAll(bot.times().breaking);
            bot.times().placing.clear();
            bot.times().breaking.clear();
            sentBack += bot.client().timesSentBack.getAndSet(0);
            if (!bot.explorer()) {
                dirt += bot.client().count(Items.DIRT) - DIRT_EACH + (level.getBlockState(bot.dirt()).is(Blocks.DIRT) ? 1 : 0);
                dirt += level.getEntitiesOfClass(ItemEntity.class, new AABB(bot.home()).inflate(40), item -> item.getItem().is(Items.DIRT))
                        .stream().mapToInt(item -> item.getItem().getCount()).sum();
            }
        }
        String report = String.format("%.0f s: %.2f TPS, %d ms worst tick, placing %s, breaking %s, sent back %d times, dirt too many (+) or lost (-): %+d", seconds,
                this.ticks / seconds, this.worstTick / 1_000, summary(placing), summary(breaking), sentBack, dirt);
        Cost.restart();
        this.reportedAt = Clock.now();
        this.ticks = 0;
        this.worstTick = 0;
        return report;
    }

    private static String summary(List<Long> times) {
        if (times.isEmpty()) {
            return "never";
        }
        times.sort(null);
        return String.format("%d times: median %d ms, 95%% under %d ms, worst %d ms", times.size(), times.get(times.size() / 2) / 1_000,
                times.get(times.size() * 95 / 100) / 1_000, times.getLast() / 1_000);
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) {
        long now = Clock.now();
        this.ticks++;
        this.worstTick = this.lastTick == 0 ? 0 : Math.max(this.worstTick, now - this.lastTick);
        this.lastTick = now;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    void onPlace(BlockEvent.EntityPlaceEvent event) {
        for (Bot bot : this.bots) {
            if (event.getEntity() == bot.client().player && bot.times().askedToPlace != 0) {
                bot.times().placing.add(Clock.now() - bot.times().askedToPlace);
                bot.times().askedToPlace = 0;
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    void onBreak(BlockEvent.BreakEvent event) {
        for (Bot bot : this.bots) {
            if (event.getPlayer() == bot.client().player && bot.times().askedToBreak != 0) {
                bot.times().breaking.add(Clock.now() - bot.times().askedToBreak);
                bot.times().askedToBreak = 0;
            }
        }
    }

    /** Gives every bot that stays at home a farm of this many animals and villagers. */
    private void setMobs(ServerLevel level, int each) {
        this.mobs.forEach(Entity::discard);
        this.mobs.clear();
        for (Bot bot : this.bots) {
            if (bot.explorer()) {
                continue;
            }
            BlockPos pen = bot.home().offset(12, 0, 0);
            for (BlockPos pos : BlockPos.betweenClosed(pen.offset(-4, -1, -4), pen.offset(4, 5, 4))) {
                boolean wall = Math.max(Math.abs(pos.getX() - pen.getX()), Math.abs(pos.getZ() - pen.getZ())) == 4;
                level.setBlockAndUpdate(pos, (pos.getY() < pen.getY() ? Blocks.STONE : wall ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
            }
            for (int i = 0; i < each; i++) {
                Mob mob = List.of(EntityType.COW, EntityType.SHEEP, EntityType.CHICKEN, EntityType.VILLAGER).get(i % 4).create(level);
                mob.setPos(Vec3.atBottomCenterOf(pen.offset(i % 5 - 2, 0, i / 5 % 5 - 2)));
                mob.setPersistenceRequired();
                level.addFreshEntity(mob);
                this.mobs.add(mob);
            }
        }
    }

    private void setCount(MinecraftServer server, int count) {
        while (this.bots.size() > count) {
            this.bots.removeLast().client().leave();
        }
        ServerLevel level = server.overworld();
        while (this.bots.size() < count) {
            int index = this.bots.size() + 1;
            int x = (index % 4) * APART;
            int z = (index / 4 + 1) * APART;
            level.getChunk(x >> 4, z >> 4);
            BlockPos home = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1, z);
            for (BlockPos pos : BlockPos.betweenClosed(home.offset(-3, -1, -3), home.offset(3, 4, 3))) {
                level.setBlockAndUpdate(pos, (pos.getY() < home.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
            MockClient client = new MockClient(level, "Bot" + index, Vec3.atBottomCenterOf(home));
            client.player.getInventory().setItem(0, new ItemStack(Items.DIRT, DIRT_EACH));
            client.player.setInvulnerable(true);
            client.tickLikeARealPlayer();
            boolean explorer = index % 4 == 0;
            if (explorer) {
                client.player.getAbilities().mayfly = true;
                client.player.getAbilities().flying = true;
                client.teleport(new Vec3(0, 220, z));
            }
            this.bots.add(new Bot(client, home, index * 7, explorer, new Times()));
        }
        this.active = List.copyOf(this.bots);
    }

    private void play() {
        for (int tick = 0; ; tick++) {
            try {
                Thread.sleep(50);
                for (Bot bot : this.active) {
                    this.act(bot, tick);
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                LogUtils.getLogger().error("NETWORKED_BOTS FAIL", e);
            }
        }
    }

    /** Moves every tick, and builds and digs up the same block of dirt every two seconds. */
    private void act(Bot bot, int time) {
        int tick = time + bot.offset();
        if (bot.explorer()) {
            // Always over new land, as fast as a fast elytra flight or a jet.
            Vec3 sentBackTo = bot.client().sentBackTo;
            if (sentBackTo != null) {
                bot.client().sentBackTo = null;
                bot.times().travelled = sentBackTo.x;
            }
            bot.times().travelled += this.exploring ? 0.6 : 0;
            bot.client().sendMove(new Vec3(bot.times().travelled, 220, bot.home().getZ()));
            return;
        }
        // Fetches the mined dirt, and stays out of the way of the next block.
        double aside = tick % 40 >= 27 && tick % 40 < 38 ? 1.6 : 0;
        double angle = tick * 0.1;
        // Looks down, so that thrown items land at the feet and are picked up again.
        bot.client().send(new ServerboundMovePlayerPacket.PosRot(bot.home().getX() + 0.5 + aside + Math.cos(angle) * 0.6, bot.home().getY(),
                bot.home().getZ() + 0.5 + Math.sin(angle) * 0.6, 0, 90, true));
        BlockPos dirt = bot.dirt();
        switch (tick % 40) {
            case 2 -> {
                bot.times().askedToPlace = Clock.now();
                bot.client().send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atBottomCenterOf(dirt), Direction.UP, dirt.below(), false), tick));
            }
            case 6 -> bot.client().send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, dirt, Direction.UP, tick));
            case 26 -> {
                bot.times().askedToBreak = Clock.now();
                bot.client().send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, dirt, Direction.UP, tick));
            }
            case 30 -> bot.client().send(new ServerboundPlayerActionPacket(Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN));
            case 10, 14, 18 -> bot.client().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
            default -> {}
        }
    }

    @SubscribeEvent
    void onStopping(ServerStoppingEvent event) {
        this.setCount(event.getServer(), 0);
    }
}
