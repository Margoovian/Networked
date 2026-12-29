package dev.networked.selftest;

import dev.networked.server.lane.PlayerLane;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** FTB Ultimine on a moving ship. Only registered when both mods are loaded. */
@PrefixGameTestTemplate(false)
public final class ShipUltimineTests {
    /** Half of the 15 ticks that an iron pickaxe needs. */
    private static final long EARLY_MILLIS = 350;

    /** Added to the early part, this is longer than the digging time. */
    private static final long REMAINING_MILLIS = 500;

    @GameTest(templateNamespace = "networkedselftest", template = "empty", batch = "shipultimine", timeoutTicks = 200)
    public static void veinOnAMovingShip(GameTestHelper helper) {
        UltimineTests.repairArchitectury();
        Ship ship = new Ship(helper, new Vec3(8, 0, 0));
        List<BlockPos> vein = BlockPos.betweenClosedStream(3, 1, 7, 5, 3, 7).map(BlockPos::immutable).toList();
        vein.forEach(ore -> ship.set(ore.getX(), ore.getY(), ore.getZ(), Blocks.COAL_ORE.defaultBlockState()));
        BlockPos target = ship.block(4, 2, 7);

        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        MockClient miner = joinFacingTheVein(helper, ship, pickaxe);

        helper.startSequence()
                .thenIdle(20)
                .thenExecute(() -> {
                    PlayerLane.useEverySafePoint(true);
                    digEarlyAndLetGoOfTheKey(helper, miner, target);
                    UltimineTests.sleep(REMAINING_MILLIS);
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    PlayerLane.useEverySafePoint(false);

                    long left = vein.stream().filter(ore -> !ship.get(ore.getX(), ore.getY(), ore.getZ()).isAir()).count();
                    List<ItemEntity> lying = helper.getLevel()
                            .getEntitiesOfClass(ItemEntity.class, ship.surroundings(), entity -> entity.getItem().is(Items.COAL));
                    int coal = miner.count(Items.COAL) + lying.stream().mapToInt(entity -> entity.getItem().getCount()).sum();
                    int wear = pickaxe.getDamageValue();

                    lying.forEach(ItemEntity::discard);
                    miner.leave();
                    ship.remove();

                    helper.assertTrue(left == 0 && coal == 9 && wear == 9,
                            left + " ores left, " + coal + " coal and " + wear + " wear");
                })
                .thenSucceed();
    }

    private static MockClient joinFacingTheVein(GameTestHelper helper, Ship ship, ItemStack pickaxe) {
        Vec3 middle = ship.aboard(4.5, 1, 4.5);
        MockClient miner = new MockClient(helper.getLevel(), "shipminer", ship.inWorld(middle));
        miner.letServerTick();
        miner.player.getInventory().setItem(0, pickaxe);

        // Yaw 0 is towards the vein. Twice, for the same reason as in ShipTests.Voyage.join.
        for (int i = 0; i < 2; i++) {
            miner.send(new ServerboundMovePlayerPacket.PosRot(middle.x, middle.y, middle.z, 0, 0, true));
        }

        return miner;
    }

    private static void digEarlyAndLetGoOfTheKey(GameTestHelper helper, MockClient miner, BlockPos target) {
        miner.send(UltimineTests.keyPacket(true));
        miner.send(new ServerboundPlayerActionPacket(Action.START_DESTROY_BLOCK, target, Direction.NORTH, 1));
        miner.awaitNetwork();
        PlayerLane.safePoint(helper.getLevel());

        UltimineTests.sleep(EARLY_MILLIS);

        miner.send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, target, Direction.NORTH, 2));
        miner.send(UltimineTests.keyPacket(false));
        miner.awaitNetwork();
        PlayerLane.safePoint(helper.getLevel());
    }
}
