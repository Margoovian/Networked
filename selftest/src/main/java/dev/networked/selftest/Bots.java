package dev.networked.selftest;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.logging.LogUtils;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Cost;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Simulated players for a dedicated server, controlled with {@code /bots <count>}. They live in different places, so each
 * keeps its own chunks and mobs running, and they dig, build, throw and pick up things like a real client would. Every
 * fourth one explores new land.
 */
final class Bots {
    private static final int APART = 320;
    private static final int BOTS_PER_ROW = 4;
    private static final int DIRT_EACH = 64;
    private static final int PEN_RADIUS = 4;

    private static final int TICK_MILLIS = 50;

    /** Every two seconds, a bot starts over with the same block of dirt. */
    private static final int ROUTINE_TICKS = 40;

    private static final double WALK_RADIUS = 0.6;
    private static final int FLIGHT_HEIGHT = 220;

    /** As fast as a fast elytra flight or a jet. */
    private static final double FLIGHT_BLOCKS_PER_TICK = 0.6;

    private static final int MICROS_PER_MILLI = 1_000;
    private static final double MICROS_PER_SECOND = 1e6;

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
    private final List<Mob> mobs = new ArrayList<>();

    /** A copy of the list of bots, for the thread that plays them. */
    private volatile List<Bot> active = List.of();

    private volatile boolean exploring = true;

    private long lastTick;

    // Since the last report
    private long reportedAt = Clock.now();
    private long worstTick;
    private int ticks;

    Bots() {
        Thread thread = new Thread(this::play, "Bots");
        thread.setDaemon(true);
        thread.start();
    }

    @SubscribeEvent
    void onRegisterCommands(RegisterCommandsEvent event) {
        var count = Commands.argument("count", IntegerArgumentType.integer(0, 40)).executes(this::changeCount);
        var each = Commands.argument("each", IntegerArgumentType.integer(0, 1_000)).executes(this::changeMobs);
        var networked = Commands.argument("on", BoolArgumentType.bool()).executes(Bots::switchNetworked);
        var feature = Commands.argument("feature", StringArgumentType.word()).executes(Bots::switchToOneFeature);
        var explore = Commands.argument("on", BoolArgumentType.bool()).executes(this::switchExploring);

        event.getDispatcher().register(Commands.literal("bots")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
                .then(count)
                .then(Commands.literal("mobs").then(each))
                .then(Commands.literal("networked").then(networked))
                .then(Commands.literal("only").then(feature))
                .then(Commands.literal("explore").then(explore))
                .then(Commands.literal("report").executes(this::sendReport)));
    }

    private int changeCount(CommandContext<CommandSourceStack> context) {
        this.setCount(context.getSource().getServer(), IntegerArgumentType.getInteger(context, "count"));
        context.getSource().sendSuccess(() -> Component.literal(this.bots.size() + " bots"), false);
        return this.bots.size();
    }

    private int changeMobs(CommandContext<CommandSourceStack> context) {
        this.setMobs(context.getSource().getServer().overworld(), IntegerArgumentType.getInteger(context, "each"));
        return 1;
    }

    private static int switchNetworked(CommandContext<CommandSourceStack> context) {
        ServerSettings.setAll(BoolArgumentType.getBool(context, "on"));
        return 1;
    }

    /** For finding out what each part costs. */
    private static int switchToOneFeature(CommandContext<CommandSourceStack> context) {
        String feature = StringArgumentType.getString(context, "feature");

        ServerSettings.setAll(false);
        ServerConfig.PLAYER_LANE.set(feature.startsWith("lane"));
        ServerConfig.REAL_TIME_PLAYERS.set(feature.endsWith("players"));
        return 1;
    }

    private int switchExploring(CommandContext<CommandSourceStack> context) {
        this.exploring = BoolArgumentType.getBool(context, "on");
        return 1;
    }

    private int sendReport(CommandContext<CommandSourceStack> context) {
        String report = this.report(context.getSource().getLevel());
        context.getSource().sendSuccess(() -> Component.literal(report), false);
        return 1;
    }

    /** Everything since the last report. */
    private String report(ServerLevel level) {
        double seconds = (Clock.now() - this.reportedAt) / MICROS_PER_SECOND;
        List<Long> placing = new ArrayList<>();
        List<Long> breaking = new ArrayList<>();
        int extraDirt = 0;
        int sentBack = 0;

        for (Bot bot : this.bots) {
            placing.addAll(bot.times().placing);
            breaking.addAll(bot.times().breaking);
            bot.times().placing.clear();
            bot.times().breaking.clear();
            sentBack += bot.client().timesSentBack.getAndSet(0);

            if (!bot.explorer()) {
                extraDirt += countDirt(level, bot) - DIRT_EACH;
            }
        }

        String report = String.format(
                "%.0f s: %.2f TPS, %d ms worst tick, placing %s, breaking %s, sent back %d times, dirt too many (+) or lost (-): %+d",
                seconds,
                this.ticks / seconds,
                this.worstTick / MICROS_PER_MILLI,
                summary(placing),
                summary(breaking),
                sentBack,
                extraDirt);

        Cost.restart();
        this.reportedAt = Clock.now();
        this.ticks = 0;
        this.worstTick = 0;
        return report;
    }

    /** In the bot's inventory, in the block that it builds and digs up, and lying around its home. */
    private static int countDirt(ServerLevel level, Bot bot) {
        int dirt = bot.client().count(Items.DIRT);

        if (level.getBlockState(bot.dirt()).is(Blocks.DIRT)) {
            dirt++;
        }

        AABB surroundings = new AABB(bot.home()).inflate(40);
        List<ItemEntity> lying = level.getEntitiesOfClass(ItemEntity.class, surroundings, item -> item.getItem().is(Items.DIRT));

        for (ItemEntity item : lying) {
            dirt += item.getItem().getCount();
        }

        return dirt;
    }

    private static String summary(List<Long> times) {
        if (times.isEmpty()) {
            return "never";
        }

        times.sort(null);
        int count = times.size();
        long median = times.get(count / 2) / MICROS_PER_MILLI;
        long percentile95 = times.get(count * 95 / 100) / MICROS_PER_MILLI;
        long worst = times.getLast() / MICROS_PER_MILLI;

        return String.format("%d times: median %d ms, 95%% under %d ms, worst %d ms", count, median, percentile95, worst);
    }

    @SubscribeEvent
    void onServerTick(ServerTickEvent.Post event) {
        long now = Clock.now();
        this.ticks++;

        if (this.lastTick == 0) {
            this.worstTick = 0;
        } else {
            this.worstTick = Math.max(this.worstTick, now - this.lastTick);
        }

        this.lastTick = now;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    void onPlace(BlockEvent.EntityPlaceEvent event) {
        for (Bot bot : this.bots) {
            Times times = bot.times();

            if (event.getEntity() == bot.client().player && times.askedToPlace != 0) {
                times.placing.add(Clock.now() - times.askedToPlace);
                times.askedToPlace = 0;
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    void onBreak(BreakBlockEvent event) {
        for (Bot bot : this.bots) {
            Times times = bot.times();

            if (event.getPlayer() == bot.client().player && times.askedToBreak != 0) {
                times.breaking.add(Clock.now() - times.askedToBreak);
                times.askedToBreak = 0;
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
            buildPen(level, pen);
            this.fillPen(level, pen, each);
        }
    }

    /** A stone floor with glass walls around it. */
    private static void buildPen(ServerLevel level, BlockPos pen) {
        BlockPos lowest = pen.offset(-PEN_RADIUS, -1, -PEN_RADIUS);
        BlockPos highest = pen.offset(PEN_RADIUS, 5, PEN_RADIUS);

        for (BlockPos position : BlockPos.betweenClosed(lowest, highest)) {
            level.setBlockAndUpdate(position, penBlock(pen, position).defaultBlockState());
        }
    }

    private static Block penBlock(BlockPos pen, BlockPos position) {
        if (position.getY() < pen.getY()) {
            return Blocks.STONE;
        }

        int distanceX = Math.abs(position.getX() - pen.getX());
        int distanceZ = Math.abs(position.getZ() - pen.getZ());
        boolean wall = Math.max(distanceX, distanceZ) == PEN_RADIUS;

        return wall ? Blocks.GLASS : Blocks.AIR;
    }

    /** Spreads the mobs over the middle 5 by 5 blocks. */
    private void fillPen(ServerLevel level, BlockPos pen, int count) {
        List<EntityType<? extends Mob>> kinds = List.of(EntityTypes.COW, EntityTypes.SHEEP, EntityTypes.CHICKEN, EntityTypes.VILLAGER);

        for (int i = 0; i < count; i++) {
            int offsetX = i % 5 - 2;
            int offsetZ = i / 5 % 5 - 2;

            Mob mob = kinds.get(i % kinds.size()).create(level, EntitySpawnReason.COMMAND);
            mob.setPos(Vec3.atBottomCenterOf(pen.offset(offsetX, 0, offsetZ)));
            mob.setPersistenceRequired();
            level.addFreshEntity(mob);
            this.mobs.add(mob);
        }
    }

    private void setCount(MinecraftServer server, int count) {
        while (this.bots.size() > count) {
            this.bots.removeLast().client().leave();
        }

        while (this.bots.size() < count) {
            this.bots.add(createBot(server.overworld(), this.bots.size() + 1));
        }

        this.active = List.copyOf(this.bots);
    }

    private static Bot createBot(ServerLevel level, int number) {
        int column = number % BOTS_PER_ROW;
        int row = number / BOTS_PER_ROW + 1;
        BlockPos home = buildHome(level, column * APART, row * APART);

        MockClient client = new MockClient(level, "Bot" + number, Vec3.atBottomCenterOf(home));
        client.player.getInventory().setItem(0, new ItemStack(Items.DIRT, DIRT_EACH));
        client.player.setPermanentlyInvulnerable(true);
        client.tickLikeARealPlayer();

        boolean explorer = column == 0;

        if (explorer) {
            client.player.getAbilities().mayfly = true;
            client.player.getAbilities().flying = true;
            client.teleport(new Vec3(0, FLIGHT_HEIGHT, home.getZ()));
        }

        // Spreads the bots over the routine, so that they do not all dig in the same tick.
        int offset = number * 7;
        return new Bot(client, home, offset, explorer, new Times());
    }

    /** A flat piece of stone on top of the land, with some air above it. */
    private static BlockPos buildHome(ServerLevel level, int x, int z) {
        // Loads the chunk, so that its height is known.
        level.getChunk(x >> 4, z >> 4);
        BlockPos home = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1, z);

        for (BlockPos position : BlockPos.betweenClosed(home.offset(-3, -1, -3), home.offset(3, 4, 3))) {
            Block block = position.getY() < home.getY() ? Blocks.STONE : Blocks.AIR;
            level.setBlockAndUpdate(position, block.defaultBlockState());
        }

        return home;
    }

    /** Runs on the bots' own thread. */
    private void play() {
        for (int tick = 0; ; tick++) {
            try {
                Thread.sleep(TICK_MILLIS);

                for (Bot bot : this.active) {
                    this.act(bot, tick + bot.offset());
                }
            } catch (InterruptedException exception) {
                return;
            } catch (RuntimeException exception) {
                LogUtils.getLogger().error("NETWORKED_BOTS FAIL", exception);
            }
        }
    }

    private void act(Bot bot, int tick) {
        if (bot.explorer()) {
            this.fly(bot);
        } else {
            walk(bot, tick);
            useDirt(bot, tick);
        }
    }

    /** Always over new land. */
    private void fly(Bot bot) {
        Vec3 sentBackTo = bot.client().sentBackTo;

        if (sentBackTo != null) {
            bot.client().sentBackTo = null;
            bot.times().travelled = sentBackTo.x;
        }

        if (this.exploring) {
            bot.times().travelled += FLIGHT_BLOCKS_PER_TICK;
        }

        bot.client().sendMove(new Vec3(bot.times().travelled, FLIGHT_HEIGHT, bot.home().getZ()));
    }

    /** Walks in small circles around its home. */
    private static void walk(Bot bot, int tick) {
        int step = tick % ROUTINE_TICKS;
        // Fetches the mined dirt, and stays out of the way of the next block.
        boolean fetching = step >= 27 && step < 38;
        double aside = fetching ? 1.6 : 0;
        double angle = tick * 0.1;

        double x = bot.home().getX() + 0.5 + aside + Math.cos(angle) * WALK_RADIUS;
        double z = bot.home().getZ() + 0.5 + Math.sin(angle) * WALK_RADIUS;

        // Looks down, so that thrown items land at the feet and are picked up again.
        bot.client().sendMove(new ServerboundMovePlayerPacket.PosRot(x, bot.home().getY(), z, 0, 90, true, false));
    }

    /** Builds and digs up the same block of dirt, and throws one away to pick it up again. */
    private static void useDirt(Bot bot, int tick) {
        MockClient client = bot.client();
        BlockPos dirt = bot.dirt();

        switch (tick % ROUTINE_TICKS) {
            case 2 -> {
                BlockHitResult hit = new BlockHitResult(Vec3.atBottomCenterOf(dirt), Direction.UP, dirt.below(), false);
                bot.times().askedToPlace = Clock.now();
                client.send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, tick));
            }
            case 6 -> client.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, dirt, Direction.UP, tick));
            case 10, 14, 18 -> client.send(ServerboundPunchPacket.INSTANCE);
            case 26 -> {
                bot.times().askedToBreak = Clock.now();
                client.send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, dirt, Direction.UP, tick));
            }
            case 30 -> client.send(new ServerboundPlayerActionPacket(Action.DROP_ITEM, BlockPos.ZERO, Direction.DOWN));
            default -> {}
        }
    }

    @SubscribeEvent
    void onStopping(ServerStoppingEvent event) {
        this.setCount(event.getServer(), 0);
    }
}
