package dev.networked.selftest;

import com.mojang.authlib.GameProfile;
import dev.networked.server.ServerConfig;
import dev.networked.server.clock.Timestamped;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Server-side mining rules. Dirt takes 15 ticks (750 ms) by hand.
 * The test server ticks as fast as it can, so these tests measure real time rather than ticks.
 */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class MiningGameTests {
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final long TICK_MILLIS = 50;

    /** How long dirt takes by hand. */
    private static final long DIRT_MILLIS = 750;

    /** Digs that began this long before now can all be over already. */
    private static final long LONG_AGO_NANOS = 10_000 * NANOS_PER_MILLI;

    private static final int NO_TICK_LIMIT = 10_000_000;
    private static final int MAX_BUILD_HEIGHT = 320;

    private static final BlockPos FIRST = new BlockPos(3, 2, 4);
    private static final BlockPos SECOND = new BlockPos(4, 2, 4);
    private static final BlockPos THIRD = new BlockPos(5, 2, 4);
    private static final List<BlockPos> BLOCKS = List.of(FIRST, SECOND, THIRD);
    private static final BlockPos FLOOR = new BlockPos(4, 1, 2);

    /** What a lag spike does: both packets arrived on time but are handled in the same tick. */
    @GameTest(template = "empty", batch = "realtime")
    public static void lateHandlingStillBreaksTheBlock(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long now = System.nanoTime();

        dig(helper, player, FIRST, now - DIRT_MILLIS * NANOS_PER_MILLI, now);

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        leave(player);
        helper.succeed();
    }

    /** The same packets without the mod's timing. Proves the test above is testing something. */
    @GameTest(template = "empty", batch = "vanilla")
    public static void vanillaRefusesLateHandling(GameTestHelper helper) {
        ServerConfig.REAL_TIME_MINING.set(false);

        try {
            ServerPlayer player = playerWithDirt(helper);
            long now = System.nanoTime();

            dig(helper, player, FIRST, now - DIRT_MILLIS * NANOS_PER_MILLI, now);

            helper.assertBlockPresent(Blocks.DIRT, FIRST);
            leave(player);
        } finally {
            ServerConfig.REAL_TIME_MINING.set(true);
        }

        helper.succeed();
    }

    /** A cheating client claims three blocks at once. Judged by packet times alone, each takes its full time in turn. */
    @GameTest(template = "empty", batch = "realtime")
    public static void claimedDigsAreNotParallel(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long start = System.nanoTime() - LONG_AGO_NANOS;

        BLOCKS.forEach(position -> dig(helper, player, position, start, start));

        for (int i = 0; i < BLOCKS.size(); i++) {
            long due = start + dueMillis(i) * NANOS_PER_MILLI;
            long oneTickEarlier = due - TICK_MILLIS * NANOS_PER_MILLI;

            // Any digging packet makes the server catch up to the time it arrived.
            send(helper, player, Action.ABORT_DESTROY_BLOCK, THIRD, oneTickEarlier);
            helper.assertBlockPresent(Blocks.DIRT, BLOCKS.get(i));

            send(helper, player, Action.ABORT_DESTROY_BLOCK, THIRD, due);
            helper.assertBlockPresent(Blocks.AIR, BLOCKS.get(i));
        }

        leave(player);
        helper.succeed();
    }

    /**
     * The same in real time, without further packets. The server may stall for seconds while it creates test worlds, so
     * this checks that each block breaks in the first tick that begins after it is due, however late that tick is.
     */
    @GameTest(template = "empty", batch = "realtime", timeoutTicks = NO_TICK_LIMIT)
    public static void pendingBlocksBreakWhenDue(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long[] start = new long[1];
        long[] previousTick = {System.nanoTime()};

        helper.onEachTick(() -> {
            long now = System.nanoTime();
            boolean started = start[0] != 0;

            if (started) {
                long elapsed = (now - start[0]) / NANOS_PER_MILLI;
                long tickBeganAfter = (previousTick[0] - start[0]) / NANOS_PER_MILLI;
                assertBrokenOnlyWhenDue(helper, elapsed, tickBeganAfter);

                if (helper.getBlockState(THIRD).isAir()) {
                    leave(player);
                    helper.succeed();
                }
            } else if (now - previousTick[0] < TICK_MILLIS * NANOS_PER_MILLI) {
                // Starting during a stall would prove nothing about breaking too early.
                start[0] = now;
                BLOCKS.forEach(position -> dig(helper, player, position, now, now));
            }

            previousTick[0] = now;
        });
    }

    /** Both times are in milliseconds since the digs were claimed. */
    private static void assertBrokenOnlyWhenDue(GameTestHelper helper, long elapsed, long tickBeganAfter) {
        for (int i = 0; i < BLOCKS.size(); i++) {
            if (helper.getBlockState(BLOCKS.get(i)).isAir()) {
                boolean lateEnough = elapsed >= dueMillis(i) - TICK_MILLIS;
                helper.assertTrue(lateEnough, "Block " + i + " broke too early, after " + elapsed + " ms");
            } else {
                boolean stillWaiting = tickBeganAfter < dueMillis(i);
                helper.assertTrue(stillWaiting, "Block " + i + " was still there in a tick that began after " + tickBeganAfter + " ms");
            }
        }
    }

    /** Finishing a block in mid-air looks 5 times too early to the server. That must not hold up the next block. */
    @GameTest(template = "empty", batch = "realtime")
    public static void jumpingDoesNotDelayTheNextBlock(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long firstStart = System.nanoTime() - LONG_AGO_NANOS;
        long secondStart = firstStart + 1000 * NANOS_PER_MILLI;

        player.setOnGround(false);
        dig(helper, player, FIRST, firstStart, firstStart + DIRT_MILLIS * NANOS_PER_MILLI);
        helper.assertBlockPresent(Blocks.DIRT, FIRST);

        player.setOnGround(true);
        dig(helper, player, SECOND, secondStart, secondStart + DIRT_MILLIS * NANOS_PER_MILLI);

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        helper.assertBlockPresent(Blocks.AIR, SECOND);
        leave(player);
        helper.succeed();
    }

    /** Switching to a worse tool for the next block must not slow down the pending one, and with it the next. */
    @GameTest(template = "empty", batch = "realtime")
    public static void switchingToolsDoesNotDelayTheNextBlock(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        helper.setBlock(FIRST, Blocks.STONE);
        long firstStart = System.nanoTime() - LONG_AGO_NANOS;
        long secondStart = firstStart + 400 * NANOS_PER_MILLI;

        // The pickaxe needs 8 ticks for the stone, so 100 ms is too early.
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        dig(helper, player, FIRST, firstStart, firstStart + 100 * NANOS_PER_MILLI);
        helper.assertBlockPresent(Blocks.STONE, FIRST);

        // An empty slot. By hand, the stone would need 150 ticks.
        player.getInventory().selected = 1;
        dig(helper, player, SECOND, secondStart, secondStart + DIRT_MILLIS * NANOS_PER_MILLI);

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        helper.assertBlockPresent(Blocks.AIR, SECOND);
        leave(player);
        helper.succeed();
    }

    /** A block that is nowhere near finished is left to vanilla, and does not hold up the next one. */
    @GameTest(template = "empty", batch = "realtime")
    public static void hopelessDigDoesNotDelayTheNextBlock(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        helper.setBlock(FIRST, Blocks.OBSIDIAN);
        long start = System.nanoTime() - LONG_AGO_NANOS;

        dig(helper, player, FIRST, start, start);
        dig(helper, player, SECOND, start, start + DIRT_MILLIS * NANOS_PER_MILLI);

        helper.assertBlockPresent(Blocks.OBSIDIAN, FIRST);
        helper.assertBlockPresent(Blocks.AIR, SECOND);
        leave(player);
        helper.succeed();
    }

    /** Dropping an item uses the same packet type. Its time must not be used for a dig that another mod starts. */
    @GameTest(template = "empty", batch = "realtime")
    public static void otherActionsDoNotBackdateDigs(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);

        send(helper, player, Action.DROP_ITEM, FIRST, System.nanoTime() - LONG_AGO_NANOS);
        digWithoutPacket(helper, player, Action.START_DESTROY_BLOCK, 1);
        digWithoutPacket(helper, player, Action.STOP_DESTROY_BLOCK, 2);

        helper.assertBlockPresent(Blocks.DIRT, FIRST);
        leave(player);
        helper.succeed();
    }

    /** Machines that mine with a fake player tick it themselves, at their own speed. */
    @GameTest(template = "empty", batch = "realtime")
    public static void fakePlayersMineAsInVanilla(GameTestHelper helper) {
        leave(playerWithDirt(helper));
        FakePlayer player = FakePlayerFactory.getMinecraft(helper.getLevel());
        standOnFloor(helper, player);

        digWithoutPacket(helper, player, Action.START_DESTROY_BLOCK, 1);

        for (int i = 0; i < 15; i++) {
            player.gameMode.tick();
        }

        digWithoutPacket(helper, player, Action.STOP_DESTROY_BLOCK, 2);

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        helper.succeed();
    }

    /** Vanilla's tick count and the clock are unrelated numbers, so switching must not look like time passing. */
    @GameTest(template = "empty", batch = "vanilla")
    public static void enablingMidDigDoesNotFinishIt(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long now = System.nanoTime();

        ServerConfig.REAL_TIME_MINING.set(false);

        try {
            send(helper, player, Action.START_DESTROY_BLOCK, FIRST, now);
        } finally {
            ServerConfig.REAL_TIME_MINING.set(true);
        }

        send(helper, player, Action.STOP_DESTROY_BLOCK, FIRST, now);

        helper.assertBlockPresent(Blocks.DIRT, FIRST);
        leave(player);
        helper.succeed();
    }

    /** Blocks that are already waiting when the feature is switched off still get finished. */
    @GameTest(template = "empty", batch = "vanilla")
    public static void disablingKeepsPendingBlocks(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long start = System.nanoTime() - LONG_AGO_NANOS;

        dig(helper, player, FIRST, start, start);
        helper.assertBlockPresent(Blocks.DIRT, FIRST);

        ServerConfig.REAL_TIME_MINING.set(false);

        try {
            player.gameMode.tick();
        } finally {
            ServerConfig.REAL_TIME_MINING.set(true);
        }

        helper.assertBlockPresent(Blocks.AIR, FIRST);
        leave(player);
        helper.succeed();
    }

    /** Someone swaps the block while it is waiting. The new block must survive. */
    @GameTest(template = "empty", batch = "realtime", timeoutTicks = NO_TICK_LIMIT)
    public static void replacedBlockIsNotBroken(GameTestHelper helper) {
        ServerPlayer player = playerWithDirt(helper);
        long start = System.nanoTime();

        dig(helper, player, FIRST, start, start);
        helper.setBlock(FIRST, Blocks.SAND.defaultBlockState());
        helper.setBlock(FIRST.below(), Blocks.STONE);

        helper.onEachTick(() -> {
            if (System.nanoTime() - start > 2 * DIRT_MILLIS * NANOS_PER_MILLI) {
                helper.assertBlockPresent(Blocks.SAND, FIRST);
                leave(player);
                helper.succeed();
            }
        });
    }

    /**
     * When the server finishes the given block of three claimed at once. As in vanilla, the starting tick counts as a
     * full tick of progress, so it is one tick less than the digging time. The clock's rounding can take off one more.
     */
    private static long dueMillis(int index) {
        return DIRT_MILLIS * (index + 1) - TICK_MILLIS;
    }

    private static void dig(GameTestHelper helper, ServerPlayer player, BlockPos position, long startedAt, long finishedAt) {
        send(helper, player, Action.START_DESTROY_BLOCK, position, startedAt);
        send(helper, player, Action.STOP_DESTROY_BLOCK, position, finishedAt);
    }

    private static void send(GameTestHelper helper, ServerPlayer player, Action action, BlockPos position, long arrival) {
        ServerboundPlayerActionPacket packet = new ServerboundPlayerActionPacket(action, helper.absolutePos(position), Direction.UP, 1);
        ((Timestamped) packet).networked$markArrival(arrival);
        player.connection.handlePlayerAction(packet);
    }

    /** Digs the first block the way other mods do, so there is no arrival time. */
    private static void digWithoutPacket(GameTestHelper helper, ServerPlayer player, Action action, int sequence) {
        player.gameMode.handleBlockBreakAction(helper.absolutePos(FIRST), action, Direction.UP, MAX_BUILD_HEIGHT, sequence);
    }

    private static ServerPlayer playerWithDirt(GameTestHelper helper) {
        for (BlockPos position : BLOCKS) {
            helper.setBlock(position, Blocks.DIRT);
        }

        helper.setBlock(FLOOR, Blocks.STONE);

        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "net-tester"), false);
        ServerPlayer player = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());

        // The channel attaches itself to the connection, which has none otherwise.
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        MockClient.negotiate(connection);

        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        standOnFloor(helper, player);

        return player;
    }

    private static void standOnFloor(GameTestHelper helper, ServerPlayer player) {
        BlockPos feet = helper.absolutePos(FLOOR.above());
        player.moveTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        player.setOnGround(true);
    }

    private static void leave(ServerPlayer player) {
        player.server.getPlayerList().remove(player);
    }
}
