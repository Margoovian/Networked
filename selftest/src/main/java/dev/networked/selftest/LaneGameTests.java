package dev.networked.selftest;

import dev.networked.server.ServerConfig;
import dev.networked.server.lane.PlayerLane;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Players acting in the middle of a tick. Tests run during the tick, so what vanilla would do cannot happen yet. */
@GameTestHolder("networkedselftest")
@PrefixGameTestTemplate(false)
public final class LaneGameTests {
    private static final BlockPos LEVER = new BlockPos(4, 2, 4);

    private static MockClient playerAtLever(GameTestHelper h) {
        floor(h);
        h.setBlock(LEVER, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
        return new MockClient(h.getLevel(), "lane", h.absoluteVec(new Vec3(4.5, 2, 2.5)));
    }

    private static void floor(GameTestHelper h) {
        BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(pos -> h.setBlock(pos, Blocks.STONE));
    }

    private static Packet<?> use(GameTestHelper h, BlockPos pos, int sequence) {
        BlockPos at = h.absolutePos(pos);
        return new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false), sequence);
    }

    private static boolean isOn(GameTestHelper h) {
        return h.getBlockState(LEVER).getValue(LeverBlock.POWERED);
    }

    private static void reachSafePoint(GameTestHelper h) {
        PlayerLane.useEverySafePoint(true);
        try {
            PlayerLane.safePoint(h.getLevel());
        } finally {
            PlayerLane.useEverySafePoint(false);
        }
    }

    @GameTest(template = "empty", batch = "lane")
    public static void actionHappensDuringTheTick(GameTestHelper h) {
        MockClient c = playerAtLever(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            c.received.clear();
            c.send(use(h, LEVER, 7));
            c.awaitNetwork();
            h.assertTrue(!isOn(h), "The network thread must not touch the world");
            reachSafePoint(h);
            h.assertTrue(isOn(h), "The lever should be on");
            List<Object> answers = c.received.stream()
                    .filter(p -> p instanceof ClientboundBlockUpdatePacket u && u.getPos().equals(h.absolutePos(LEVER)) || p instanceof ClientboundBlockChangedAckPacket).toList();
            h.assertTrue(answers.size() == 2 && answers.getFirst() instanceof ClientboundBlockUpdatePacket
                    && answers.getLast() instanceof ClientboundBlockChangedAckPacket ack && ack.sequence() == 7, "Block first, then the answer: " + answers);
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(isOn(h), "The action ran a second time");
            c.leave();
        }).thenSucceed();
    }

    /** What a player does after a command may depend on it. */
    @GameTest(template = "empty", batch = "lane")
    public static void nothingOvertakesACommand(GameTestHelper h) {
        MockClient c = playerAtLever(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            c.send(new ServerboundChatCommandPacket("list"));
            c.send(use(h, LEVER, 1));
            c.awaitNetwork();
            reachSafePoint(h);
            h.assertTrue(!isOn(h), "The lever overtook the command");
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(isOn(h), "The lever was forgotten");
            c.leave();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "laneoff")
    public static void switchedOffMeansVanilla(GameTestHelper h) {
        MockClient c = playerAtLever(h);
        h.startSequence().thenIdle(3).thenExecute(() -> {
            ServerConfig.PLAYER_LANE.set(false);
            try {
                c.send(use(h, LEVER, 1));
                c.awaitNetwork();
                reachSafePoint(h);
                h.assertTrue(!isOn(h), "Handled during the tick although it is off");
            } finally {
                ServerConfig.PLAYER_LANE.set(true);
            }
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(isOn(h), "Vanilla should have handled it");
            c.leave();
        }).thenSucceed();
    }

    /** No tick passes for the cow in this test, as in one very slow tick. */
    @GameTest(template = "empty", batch = "laneslow")
    public static void mobsCanBeHitAgainAfterHalfASecond(GameTestHelper h) throws InterruptedException {
        MockClient c = playerAtLever(h);
        LivingEntity cow = h.spawnWithNoFreeWill(EntityType.COW, 6, 2, 6);
        var source = c.player.damageSources().playerAttack(c.player);
        cow.hurt(source, 1);
        cow.hurt(source, 1);
        float soon = cow.getHealth();
        Thread.sleep(600);
        cow.hurt(source, 1);
        float later = cow.getHealth();
        c.leave();
        h.assertTrue(soon == 9 && later == 8, "Health was " + soon + " at once and " + later + " after 0.6 s");
        h.succeed();
    }

    /**
     * Four players throw, claim and click at random while mobs, hoppers and chests tick, and the lane works between all of
     * them. No item may be lost or doubled.
     */
    @GameTest(template = "empty", batch = "lanestress", timeoutTicks = 400)
    public static void nothingIsLostUnderStress(GameTestHelper h) {
        floor(h);
        List<BlockPos> hoppers = List.of(new BlockPos(2, 2, 6), new BlockPos(6, 2, 6), new BlockPos(4, 2, 1));
        hoppers.forEach(pos -> h.setBlock(pos, Blocks.HOPPER));
        for (int i = 0; i < 12; i++) {
            h.spawn(EntityType.CHICKEN, 1 + i % 6, 3, 2 + i % 4);
        }
        List<MockClient> players = IntStream.range(0, 4)
                .mapToObj(i -> new MockClient(h.getLevel(), "stress" + i, h.absoluteVec(new Vec3(3.5 + i % 2, 2, 3.5 + i / 2)))).toList();
        players.forEach(c -> c.player.getInventory().setItem(0, new ItemStack(Items.DIRT, 64)));
        Random random = new Random(42);
        int[] worked = new int[1];
        PlayerLane.useEverySafePoint(true);
        var sequence = h.startSequence();
        for (int tick = 0; tick < 200; tick++) {
            sequence.thenExecuteAfter(1, () -> {
                for (MockClient c : players) {
                    for (int i = 0; i < 6; i++) {
                        act(h, c, random);
                    }
                }
                int total = total(h, players, hoppers);
                worked[0] += players.stream().mapToInt(c -> c.count(Items.DIRT)).sum() < 256 ? 1 : 0;
                if (total != 256) {
                    PlayerLane.useEverySafePoint(false);
                    h.fail("There are " + total + " dirt instead of 256");
                }
            });
        }
        sequence.thenExecute(() -> {
            PlayerLane.useEverySafePoint(false);
            players.forEach(MockClient::leave);
            h.assertTrue(worked[0] > 100, "Hardly anything happened");
        }).thenSucceed();
    }

    private static void act(GameTestHelper h, MockClient c, Random random) {
        BlockPos nowhere = BlockPos.ZERO;
        List<ItemEntity> items = h.getLevel().getEntitiesOfClass(ItemEntity.class, h.getBounds().inflate(4), e -> e.getItem().is(Items.DIRT));
        switch (random.nextInt(4)) {
            case 0 -> c.send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.DROP_ITEM, nowhere, Direction.DOWN));
            case 1 -> c.send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, nowhere, Direction.DOWN));
            case 2 -> c.sendMove(h.absoluteVec(new Vec3(2 + random.nextDouble() * 5, 2, 2 + random.nextDouble() * 4)));
            default -> {
                if (!items.isEmpty()) {
                    c.sendClaim(items.get(random.nextInt(items.size())));
                }
            }
        }
    }

    private static int total(GameTestHelper h, List<MockClient> players, List<BlockPos> hoppers) {
        int held = players.stream().mapToInt(c -> c.count(Items.DIRT)).sum();
        int lying = h.getLevel().getEntitiesOfClass(ItemEntity.class, h.getBounds().inflate(16), e -> e.isAlive() && e.getItem().is(Items.DIRT))
                .stream().mapToInt(e -> e.getItem().getCount()).sum();
        int stored = hoppers.stream().mapToInt(pos -> ((BaseContainerBlockEntity) h.getBlockEntity(pos)).countItem(Items.DIRT)).sum();
        return held + lying + stored;
    }
}
