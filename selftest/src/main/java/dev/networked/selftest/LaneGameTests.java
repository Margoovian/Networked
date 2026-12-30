package dev.networked.selftest;

import dev.networked.server.ServerConfig;
import dev.networked.server.lane.PlayerLane;
import dev.networked.server.lane.PlayerTicks;
import dev.networked.server.lane.Results;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Players acting in the middle of a tick. Tests run during the tick, so what vanilla would do cannot happen yet. */
public final class LaneGameTests {
    private static final BlockPos LEVER = new BlockPos(4, 2, 4);

    private static final int SLOW_ACTIONS = 40;
    private static final int SLOW_ACTION_MILLIS = 5;
    private static final int LONGEST_SAFE_POINT_MILLIS = 100;

    private static final int FLOOD_ACTIONS = 2 * PlayerLane.RESULTS_AT_ONCE;

    /** In blocks. No other test is there, so nothing has loaded the land. */
    private static final int FAR_AWAY = 10_000;

    private static final int FAILURE_CHANCES = 3;

    private static final int FAIRNESS_ROUNDS = 40;
    private static final int MILLIS_BETWEEN_ROUNDS = 60;
    private static final int SLOW_TICK_MILLIS = 15;

    private static final int STRESS_PLAYERS = 4;
    private static final int STRESS_DIRT_PER_PLAYER = 64;
    private static final int STRESS_DIRT = STRESS_PLAYERS * STRESS_DIRT_PER_PLAYER;
    private static final int STRESS_CHICKENS = 12;
    private static final int STRESS_TICKS = 200;
    private static final int STRESS_ACTIONS_PER_TICK = 6;

    @GameTest(batch = "lane")
    public static void actionHappensDuringTheTick(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    client.received.clear();

                    client.send(useBlock(helper, LEVER, 7));
                    client.awaitNetwork();
                    helper.assertTrue(!isLeverOn(helper), "The network thread must not touch the world");

                    reachSafePoint(helper);
                    helper.assertTrue(isLeverOn(helper), "The lever should be on");

                    List<Object> answers = client.received.stream()
                            .filter(packet -> isAnswerToLeverUse(helper, packet))
                            .toList();
                    helper.assertTrue(isBlockThenAck(answers, 7), "Block first, then the answer: " + answers);
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(isLeverOn(helper), "The action ran a second time");
                    client.leave();
                })
                .thenSucceed();
    }

    /** What a player does after a command may depend on it. */
    @GameTest(batch = "lane")
    public static void nothingOvertakesACommand(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    client.send(new ServerboundChatCommandPacket("list"));
                    client.send(useBlock(helper, LEVER, 1));
                    client.awaitNetwork();
                    reachSafePoint(helper);

                    helper.assertTrue(!isLeverOn(helper), "The lever overtook the command");
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(isLeverOn(helper), "The lever was forgotten");
                    client.leave();
                })
                .thenSucceed();
    }

    /** Vanilla moves the player when their client confirms the teleport, and would stop the server until the chunk is there. */
    @GameTest(batch = "lane", timeoutTicks = GameTest.NO_TICK_LIMIT)
    public static void teleportConfirmationWaitsForTheChunk(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);
        Vec3 destination = client.player.position().add(FAR_AWAY, 0, 0);
        Vec3 nextStep = destination.add(1, 0, 0);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(!isLoaded(helper, destination), "The land must not be there yet");

                    client.teleportAndSendConfirmation(destination);
                    client.sendMove(nextStep);
                    client.awaitNetwork();
                    reachSafePoint(helper);

                    helper.assertTrue(!isLoaded(helper, destination), "The server waited for the chunk");
                })
                .thenWaitUntil(() -> helper.assertTrue(client.player.position().equals(nextStep), "The player cannot move on"))
                .thenExecute(client::leave)
                .thenSucceed();
    }

    @GameTest(batch = "laneoff")
    public static void switchedOffMeansVanilla(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    ServerConfig.PLAYER_LANE.set(false);

                    try {
                        client.send(useBlock(helper, LEVER, 1));
                        client.awaitNetwork();
                        reachSafePoint(helper);

                        helper.assertTrue(!isLeverOn(helper), "Handled during the tick although it is off");
                    } finally {
                        ServerConfig.PLAYER_LANE.set(true);
                    }
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(isLeverOn(helper), "Vanilla should have handled it");
                    client.leave();
                })
                .thenSucceed();
    }

    /** A client that sends more than the server can handle must not keep the tick from ending. */
    @GameTest(batch = "laneflood")
    public static void floodDoesNotHoldUpTheTick(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);
        int[] handled = new int[1];

        Consumer<PlayerInteractEvent.RightClickBlock> slowAction = event -> {
            if (event.getEntity() == client.player) {
                handled[0]++;
                sleep(SLOW_ACTION_MILLIS);
            }
        };

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.addListener(slowAction);
                    sendLeverUses(helper, client, SLOW_ACTIONS);

                    long start = System.nanoTime();
                    reachSafePoint(helper);
                    long millis = (System.nanoTime() - start) / 1_000_000L;

                    helper.assertTrue(handled[0] > 0, "Nothing was handled");
                    helper.assertTrue(millis < LONGEST_SAFE_POINT_MILLIS, "The world waited " + millis + " ms for " + handled[0] + " actions");
                })
                .thenWaitUntil(() -> helper.assertTrue(handled[0] == SLOW_ACTIONS, "Only " + handled[0] + " actions were handled"))
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.unregister(slowAction);
                    client.leave();
                })
                .thenSucceed();
    }

    /** Sending results costs more than most packets, so nobody gets them at once without limit. */
    @GameTest(batch = "laneresults")
    public static void instantResultsAreLimited(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);
        int[] handled = new int[1];

        Consumer<PlayerInteractEvent.RightClickBlock> counter = event -> {
            if (event.getEntity() == client.player) {
                handled[0]++;
            }
        };

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.addListener(counter);
                    client.received.clear();
                    long start = System.nanoTime();
                    sendLeverUses(helper, client, FLOOD_ACTIONS);

                    // Each safe point stops after a while, so one may not be enough.
                    for (int i = 0; i < FLOOD_ACTIONS && handled[0] < FLOOD_ACTIONS; i++) {
                        reachSafePoint(helper);
                    }

                    double seconds = (System.nanoTime() - start) / 1e9;
                    double most = PlayerLane.RESULTS_AT_ONCE + PlayerLane.RESULTS_PER_SECOND * seconds + 1;
                    long results = client.received.stream().filter(ClientboundBlockChangedAckPacket.class::isInstance).count();

                    NeoForge.EVENT_BUS.unregister(counter);
                    client.leave();

                    helper.assertTrue(handled[0] == FLOOD_ACTIONS, "Only " + handled[0] + " actions were handled");
                    helper.assertTrue(results >= PlayerLane.RESULTS_AT_ONCE && results <= most, results + " results were sent at once");
                })
                .thenSucceed();
    }

    /** Vanilla disconnects a player whose tick fails. The extra ticks must not stop the server instead. */
    @GameTest(batch = "lanefailure")
    public static void failingExtraTickOnlyKicksThatPlayer(GameTestHelper helper) {
        MockClient client = playerAtLever(helper);
        client.letServerTick();
        int[] failures = new int[1];

        Consumer<PlayerTickEvent.Pre> failure = event -> {
            if (event.getEntity() == client.player && PlayerTicks.isExtra()) {
                failures[0]++;
                helper.setBlock(LEVER.above(2), Blocks.GOLD_BLOCK);
                throw new IllegalStateException("Thrown on purpose by a test");
            }
        };

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.addListener(failure);

                    try {
                        // Each time long enough for the player to be owed several ticks, and for the budget to allow one.
                        for (int i = 0; i < FAILURE_CHANCES; i++) {
                            sleep(300);
                            reachSafePoint(helper);
                        }
                    } finally {
                        NeoForge.EVENT_BUS.unregister(failure);
                    }

                    Map<?, ?> changedChunks = ObfuscationReflectionHelper.getPrivateValue(Results.class, null, "CHANGED_CHUNKS");
                    helper.assertTrue(failures[0] == 1, "The player's tick failed " + failures[0] + " times instead of once");
                    helper.assertTrue(client.wasKicked(), "The player was not disconnected");
                    helper.assertTrue(changedChunks.isEmpty(), "The failed tick left chunks in memory");
                    client.finishKick();
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    boolean isListed = client.player.level().getServer().getPlayerList().getPlayers().contains(client.player);
                    client.leave();
                    helper.assertTrue(!isListed, "The player is still in the world");
                })
                .thenSucceed();
    }

    /** When there is too little time for everyone's extra ticks, the players have to share it. */
    @GameTest(batch = "lanefairness")
    public static void extraTicksAreShared(GameTestHelper helper) {
        MockClient one = playerAtLever(helper);
        MockClient other = new MockClient(helper.getLevel(), "other", helper.absoluteVec(new Vec3(5.5, 2, 2.5)));
        one.letServerTick();
        other.letServerTick();
        int[] ticks = new int[2];

        Consumer<PlayerTickEvent.Pre> slowTick = event -> {
            if (PlayerTicks.isExtra()) {
                ticks[event.getEntity() == one.player ? 0 : 1]++;
                sleep(SLOW_TICK_MILLIS);
            }
        };

        helper.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.addListener(slowTick);

                    try {
                        for (int round = 0; round < FAIRNESS_ROUNDS; round++) {
                            if (round == FAIRNESS_ROUNDS / 2) {
                                // At first there is enough for both, until the budget knows how slow these ticks are.
                                ticks[0] = 0;
                                ticks[1] = 0;
                            }

                            sleep(MILLIS_BETWEEN_ROUNDS);
                            reachSafePoint(helper);
                        }
                    } finally {
                        NeoForge.EVENT_BUS.unregister(slowTick);
                        one.leave();
                        other.leave();
                    }

                    int fewest = Math.min(ticks[0], ticks[1]);
                    int most = Math.max(ticks[0], ticks[1]);
                    helper.assertTrue(most > 0 && fewest * 2 >= most, "One got " + ticks[0] + " extra ticks and the other " + ticks[1]);
                })
                .thenSucceed();
    }

    /** No tick passes for the cow in this test, as in one very slow tick. */
    @GameTest(batch = "laneslow")
    public static void mobsCanBeHitAgainAfterHalfASecond(GameTestHelper helper) throws InterruptedException {
        MockClient client = playerAtLever(helper);
        LivingEntity cow = helper.spawnWithNoFreeWill(EntityTypes.COW, 6, 2, 6);
        DamageSource playerAttack = client.player.damageSources().playerAttack(client.player);

        cow.hurt(playerAttack, 1);
        cow.hurt(playerAttack, 1);
        float healthAtOnce = cow.getHealth();

        Thread.sleep(600);
        cow.hurt(playerAttack, 1);
        float healthLater = cow.getHealth();

        client.leave();
        helper.assertTrue(healthAtOnce == 9 && healthLater == 8,
                "Health was " + healthAtOnce + " at once and " + healthLater + " after 0.6 s");
        helper.succeed();
    }

    /**
     * Four players throw, claim and click at random while mobs, hoppers and chests tick, and the lane works between all of
     * them. No item may be lost or doubled.
     */
    @GameTest(batch = "lanestress", timeoutTicks = 400)
    public static void nothingIsLostUnderStress(GameTestHelper helper) {
        layFloor(helper);
        List<BlockPos> hoppers = List.of(new BlockPos(2, 2, 6), new BlockPos(6, 2, 6), new BlockPos(4, 2, 1));
        hoppers.forEach(position -> helper.setBlock(position, Blocks.HOPPER));
        spawnChickens(helper);
        List<MockClient> players = joinWithDirt(helper);

        Random random = new Random(42);
        int[] ticksWithDirtOutOfHands = new int[1];
        PlayerLane.useEverySafePoint(true);
        GameTestSequence sequence = helper.startSequence();

        for (int tick = 0; tick < STRESS_TICKS; tick++) {
            sequence.thenExecuteAfter(1, () -> {
                everyoneActsAtRandom(helper, players, random);

                int total = countAllDirt(helper, players, hoppers);

                if (countHeldDirt(players) < STRESS_DIRT) {
                    ticksWithDirtOutOfHands[0]++;
                }

                if (total != STRESS_DIRT) {
                    PlayerLane.useEverySafePoint(false);
                    helper.fail("There are " + total + " dirt instead of " + STRESS_DIRT);
                }
            });
        }

        sequence
                .thenExecute(() -> {
                    PlayerLane.useEverySafePoint(false);
                    players.forEach(MockClient::leave);
                    helper.assertTrue(ticksWithDirtOutOfHands[0] > STRESS_TICKS / 2, "Hardly anything happened");
                })
                .thenSucceed();
    }

    // The lever tests

    private static MockClient playerAtLever(GameTestHelper helper) {
        layFloor(helper);
        helper.setBlock(LEVER, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
        return new MockClient(helper.getLevel(), "lane", helper.absoluteVec(new Vec3(4.5, 2, 2.5)));
    }

    private static void layFloor(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(position -> helper.setBlock(position, Blocks.STONE));
    }

    private static Packet<?> useBlock(GameTestHelper helper, BlockPos position, int sequence) {
        BlockPos absolute = helper.absolutePos(position);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(absolute), Direction.UP, absolute, false);
        return new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, sequence);
    }

    private static void sendLeverUses(GameTestHelper helper, MockClient client, int count) {
        for (int sequence = 1; sequence <= count; sequence++) {
            client.send(useBlock(helper, LEVER, sequence));
        }

        client.awaitNetwork();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static boolean isLeverOn(GameTestHelper helper) {
        return helper.getBlockState(LEVER).getValue(LeverBlock.POWERED);
    }

    private static boolean isLoaded(GameTestHelper helper, Vec3 position) {
        ChunkPos chunk = ChunkPos.containing(BlockPos.containing(position));
        return helper.getLevel().getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null;
    }

    private static void reachSafePoint(GameTestHelper helper) {
        PlayerLane.useEverySafePoint(true);

        try {
            PlayerLane.safePoint(helper.getLevel());
        } finally {
            PlayerLane.useEverySafePoint(false);
        }
    }

    private static boolean isAnswerToLeverUse(GameTestHelper helper, Object packet) {
        if (packet instanceof ClientboundBlockUpdatePacket update) {
            return update.getPos().equals(helper.absolutePos(LEVER));
        }

        return packet instanceof ClientboundBlockChangedAckPacket;
    }

    /** The block may come twice: vanilla repeats it to whoever used it. */
    private static boolean isBlockThenAck(List<Object> answers, int sequence) {
        if (answers.size() < 2) {
            return false;
        }

        boolean blockIsFirst = answers.subList(0, answers.size() - 1).stream().allMatch(ClientboundBlockUpdatePacket.class::isInstance);
        boolean ackIsLast = answers.getLast() instanceof ClientboundBlockChangedAckPacket ack && ack.sequence() == sequence;
        return blockIsFirst && ackIsLast;
    }

    // The stress test

    private static void spawnChickens(GameTestHelper helper) {
        for (int i = 0; i < STRESS_CHICKENS; i++) {
            helper.spawn(EntityTypes.CHICKEN, 1 + i % 6, 3, 2 + i % 4);
        }
    }

    /** The players stand in a square. Each has a stack of dirt in hand. */
    private static List<MockClient> joinWithDirt(GameTestHelper helper) {
        List<MockClient> players = new ArrayList<>();

        for (int i = 0; i < STRESS_PLAYERS; i++) {
            int column = i % 2;
            int row = i / 2;
            Vec3 position = helper.absoluteVec(new Vec3(3.5 + column, 2, 3.5 + row));
            players.add(new MockClient(helper.getLevel(), "stress" + i, position));
        }

        players.forEach(client -> client.player.getInventory().setItem(0, new ItemStack(Items.DIRT, STRESS_DIRT_PER_PLAYER)));
        return players;
    }

    private static void everyoneActsAtRandom(GameTestHelper helper, List<MockClient> players, Random random) {
        for (MockClient client : players) {
            for (int i = 0; i < STRESS_ACTIONS_PER_TICK; i++) {
                actAtRandom(helper, client, random);
            }
        }
    }

    private static void actAtRandom(GameTestHelper helper, MockClient client, Random random) {
        AABB surroundings = helper.getBounds().inflate(4);
        List<ItemEntity> dirtNearby = helper.getLevel()
                .getEntitiesOfClass(ItemEntity.class, surroundings, entity -> entity.getItem().is(Items.DIRT));

        switch (random.nextInt(4)) {
            case 0 -> sendAction(client, ServerboundPlayerActionPacket.Action.DROP_ITEM);
            case 1 -> sendAction(client, ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND);
            case 2 -> {
                double x = 2 + random.nextDouble() * 5;
                double z = 2 + random.nextDouble() * 4;
                client.sendMove(helper.absoluteVec(new Vec3(x, 2, z)));
            }
            default -> {
                if (!dirtNearby.isEmpty()) {
                    client.sendClaim(dirtNearby.get(random.nextInt(dirtNearby.size())));
                }
            }
        }
    }

    /** For actions on the held item, which have no block position. */
    private static void sendAction(MockClient client, ServerboundPlayerActionPacket.Action action) {
        client.send(new ServerboundPlayerActionPacket(action, BlockPos.ZERO, Direction.DOWN));
    }

    private static int countAllDirt(GameTestHelper helper, List<MockClient> players, List<BlockPos> hoppers) {
        return countHeldDirt(players) + countLyingDirt(helper) + countStoredDirt(helper, hoppers);
    }

    private static int countHeldDirt(List<MockClient> players) {
        return players.stream().mapToInt(client -> client.count(Items.DIRT)).sum();
    }

    private static int countLyingDirt(GameTestHelper helper) {
        AABB surroundings = helper.getBounds().inflate(16);
        List<ItemEntity> lyingDirt = helper.getLevel()
                .getEntitiesOfClass(ItemEntity.class, surroundings, entity -> entity.isAlive() && entity.getItem().is(Items.DIRT));

        return lyingDirt.stream().mapToInt(entity -> entity.getItem().getCount()).sum();
    }

    private static int countStoredDirt(GameTestHelper helper, List<BlockPos> hoppers) {
        int stored = 0;

        for (BlockPos position : hoppers) {
            BaseContainerBlockEntity hopper = helper.getBlockEntity(position, BaseContainerBlockEntity.class);
            stored += hopper.countItem(Items.DIRT);
        }

        return stored;
    }
}
